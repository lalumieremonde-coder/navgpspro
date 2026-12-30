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
import androidx.compose.material.icons.filled.Traffic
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
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.material.icons.filled.Cloud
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
    onOpenRides: () -> Unit = {},
    onOpenTrips: () -> Unit = {},
    onOpenRegions: () -> Unit,
    vm: MapViewModel = (androidx.compose.ui.platform.LocalContext.current.applicationContext as fr.navgps.app.NavGpsApp).mapViewModel,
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
    var showVolume by remember { mutableStateOf(false) }
    var tollsCollapsed by remember { mutableStateOf(true) }
    var dangersCollapsed by remember { mutableStateOf(true) }
    var sheetPx by remember { mutableIntStateOf(900) }
    // Navigation : hauteur de l'écran, bas des bandeaux du haut, haut des panneaux de droite (pour placer les boutons)
    var rootPx by remember { mutableIntStateOf(0) }
    var bannerBottomPx by remember { mutableIntStateOf(0) }
    var panelsTopPx by remember { mutableIntStateOf(0) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val navBarPx = androidx.compose.foundation.layout.WindowInsets.navigationBars.getBottom(density)
    fun dpPx(v: Int) = with(density) { v.dp.roundToPx() }

    // Commandes de simulation repliées par défaut ; se replient seules après 6 s sans action
    var simPanelOpen by remember { mutableStateOf(false) }
    var simTouch by remember { mutableIntStateOf(0) }
    LaunchedEffect(simPanelOpen, simTouch) { if (simPanelOpen) { kotlinx.coroutines.delay(6000); simPanelOpen = false } }
    LaunchedEffect(state.screen) { if (state.screen != Screen.NAVIGATION) simPanelOpen = false }

    Box(Modifier.fillMaxSize().onSizeChanged { rootPx = it.height }) {
        AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())

        val c = controller
        if (c != null) {
            LaunchedEffect(c, regions, settings.buildings3d, darkMap) {
                c.darkMap = darkMap
                c.applyStyle(MapStyleFactory.build(context, regions, settings.buildings3d, darkMap)) {
                    c.setCarIcon(settings.carIcon)
                    c.setPedestrian(state.mode != TravelMode.CAR)
                    state.location?.let { c.updatePosition(it, state.bearing) } ?: regions.firstOrNull()?.info?.bbox?.takeIf { it.size == 4 }?.let { b ->
                        c.flyTo(fr.navgps.app.core.LatLon((b[1] + b[3]) / 2, (b[0] + b[2]) / 2), 10.0)
                    }
                }
            }
            LaunchedEffect(c, settings.carIcon) { c.setCarIcon(settings.carIcon) }
            // Trafic en temps réel (TomTom) : couleurs sur la carte quand le bouton « Trafic » est activé
            LaunchedEffect(c, settings.trafficOn, settings.tomtomKey) {
                c.setTraffic(settings.tomtomKey.takeIf { settings.trafficOn && it.isNotBlank() })
            }
            LaunchedEffect(c, settings.map3d) { c.pitch3d = settings.map3d }
            LaunchedEffect(c, state.mode) { c.setPedestrian(state.mode != TravelMode.CAR) }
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
            // Navigation : voiture juste au-dessus du bandeau du bas
            LaunchedEffect(c, sheetPx, navBarPx) { c.navBottomPx = navBarPx + sheetPx + dpPx(12 + 46) }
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
                Screen.BROWSE -> state.trackView?.planned?.takeIf { it.size >= 2 }
                else -> null
            }
            LaunchedEffect(c, routeLine) { c.showRoute(routeLine) }
            // Trajet GPS réel enregistré (orange) comparé à l'itinéraire prévu (bleu)
            val track = state.trackView.takeIf { state.screen == Screen.BROWSE }
            LaunchedEffect(c, track) {
                c.showTrack(track?.real)
                if (track != null && track.real.size >= 2) c.overview(track.real, sheetPx + 60, listOfNotNull(track.planned.takeIf { it.size >= 2 }))
            }
            // Feux tricolores de l'itinéraire (aperçu et navigation)
            val signalRoute = if (state.screen == Screen.NAVIGATION || state.screen == Screen.ROUTE_PREVIEW) state.route else null
            LaunchedEffect(c, signalRoute, darkMap, regions) {
                kotlinx.coroutines.delay(300) // après un changement de style, la source est recréée vide
                c.showSignals(signalRoute?.let { r -> r.signals.map { d -> fr.navgps.app.core.Geo.pointAt(r.points, r.cumulative, d) } } ?: emptyList())
            }
            // Travaux signalés par TomTom (trafic activé), en aperçu et en navigation
            val works = if (state.screen == Screen.NAVIGATION || state.screen == Screen.ROUTE_PREVIEW) state.roadworks else emptyList()
            LaunchedEffect(c, works, darkMap, regions) {
                kotlinx.coroutines.delay(300)
                c.showRoadworks(works.map { it.location })
            }
            // Aperçu : autres itinéraires voiture proposés (ou l'itinéraire de l'autre mode) ;
            // erreur de route : les deux solutions proposées
            val options = if (state.screen == Screen.ROUTE_PREVIEW && state.carOptions.size > 1 && state.route?.let { r -> state.carOptions.any { it === r } } == true)
                state.carOptions else emptyList()
            val alts: List<fr.navgps.app.map.MapController.AltLine> = when {
                state.screen == Screen.NAVIGATION && state.offRoute != null -> listOf(state.offRoute!!.back.points, state.offRoute!!.fresh.points).map { fr.navgps.app.map.MapController.AltLine(it) }
                state.screen != Screen.ROUTE_PREVIEW -> emptyList()
                options.isNotEmpty() -> options.mapIndexedNotNull { i, r -> if (r === state.route) null else fr.navgps.app.map.MapController.AltLine(r.points, i) }
                else -> listOfNotNull(state.routes.entries.firstOrNull { it.key != state.mode }?.value?.points).map { fr.navgps.app.map.MapController.AltLine(it) }
            }
            // Comme sur Maps : une étiquette de durée sur chaque itinéraire, là où il se sépare des autres
            LaunchedEffect(c, alts, options, state.route) {
                val labels = if (options.isEmpty()) emptyList() else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    routeLabels(options, state.route)
                }
                c.showAlternatives(alts, labels)
            }
            c.onAlternativeTap = if (options.isNotEmpty()) { i -> vm.selectOption(i) } else null
            LaunchedEffect(c, state.screen, state.route, previewCollapsed, options.size) {
                if (state.screen == Screen.ROUTE_PREVIEW) state.route?.let {
                    kotlinx.coroutines.delay(250) // le panneau a pris sa nouvelle hauteur
                    c.overview(it.points, sheetPx + 60, options.filter { o -> o !== it }.map { o -> o.points })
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
        // Demandes venant de « Mes trajets » : voir ou rejouer un trajet enregistré
        val trackReq by app.trackRequest.collectAsState()
        LaunchedEffect(trackReq) {
            val r = trackReq ?: return@LaunchedEffect
            app.trackRequest.value = null
            val toast: (String) -> Unit = { android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_LONG).show() }
            if (r.first == "rejouer") vm.replayTrack(r.second, toast) else vm.showTrack(r.second, r.third, toast)
        }
        BackHandler(enabled = state.screen == Screen.BROWSE && state.trackView != null) { vm.closeTrack() }
        // --- Surcouches ---
        Column(
            Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AnimatedVisibility(state.screen == Screen.BROWSE || state.screen == Screen.PLACE, enter = fadeIn(), exit = fadeOut()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SearchPill(onClick = vm::openSearch, onSettings = onOpenSettings, onRides = onOpenRides)
                    // Sortie à vélo en cours : rappel discret, touche = voir la sortie
                    val live by fr.navgps.app.ride.RideRecorderService.live.collectAsState()
                    live?.let { lr ->
                        Row(
                            Modifier.clip(RoundedCornerShape(50)).background(NavColors.Night.copy(alpha = 0.92f))
                                .border(1.dp, NavColors.Success, RoundedCornerShape(50)).clickable(onClick = onOpenRides)
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(10.dp).clip(androidx.compose.foundation.shape.CircleShape).background(NavColors.Danger))
                            Spacer(Modifier.width(8.dp))
                            Text("Sortie vélo enregistrée · %.1f km".format(java.util.Locale.FRANCE, lr.distanceM / 1000), color = NavColors.Text,
                                style = MaterialTheme.typography.labelLarge, maxLines = 1)
                        }
                    }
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
                    Column(Modifier.onGloballyPositioned { bannerBottomPx = (it.positionInRoot().y + it.size.height).toInt() },
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.nav?.let { ManeuverBanner(it, state.rerouting) } ?: StartingBanner()
                        if (state.gpsLost && !state.simulating) GpsLostBanner()
                        state.weatherAlert?.let { WeatherAlertBanner(it, onClick = vm::dismissWeatherAlert) }
                        if (settings.cameraAlerts) {
                            if (settings.dangerZones) state.nav?.dangerZoneRemaining?.let { DangerZoneChip(it) }
                            else state.nav?.nextCameraMeters?.let { CameraChip(it) }
                        }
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
                        // Les panneaux s'arrêtent au-dessus du bouton du son (en bas à droite) ; au-delà, ils défilent
                        val maxPanelsPx = (rootPx - navBarPx - sheetPx - dpPx(22 + 54 + 10) - panelsTopPx).coerceAtLeast(dpPx(80))
                        Column(Modifier.fillMaxWidth()
                            .onGloballyPositioned { panelsTopPx = it.positionInRoot().y.toInt() }
                            .heightIn(max = with(density) { maxPanelsPx.toDp() })
                            .verticalScroll(rememberScrollState()),
                            horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (stops.isNotEmpty()) UpcomingStopsPanel(stops, stopsCollapsed, state.poiPrices, settings.vehicle?.energy?.priceKey, state.fuelIndex) { stopsCollapsed = !stopsCollapsed }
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
                onOpenTrips = onOpenTrips,
                onlineResults = state.onlineResults,
                onlineSearching = state.onlineSearching,
                onlineMessage = state.onlineMessage,
                onSearchOnline = vm::searchOnline,
            )
        }

        // Boutons flottants
        // En navigation : tout en bas à droite, juste au-dessus du bandeau d'arrivée (comme le compteur à gauche),
        // pour ne jamais cacher les panneaux latéraux
        // État de la circulation sur l'itinéraire voiture affiché (si une clé TomTom est enregistrée)
        LaunchedEffect(state.route, state.screen, settings.tomtomKey, settings.trafficOn) {
            if (state.screen == Screen.ROUTE_PREVIEW) vm.checkTraffic(on = settings.trafficOn)
        }
        val navFabs = state.screen == Screen.NAVIGATION
        if (state.screen == Screen.BROWSE || navFabs) {
            // Hauteur réelle du bandeau du bas (il grandit avec les commandes de simulation ou le choix d'itinéraire)
            val sheetDp = with(androidx.compose.ui.platform.LocalDensity.current) { sheetPx.toDp() }
            // Navigation : le son seul en bas à droite ; les autres boutons à gauche, au-dessus du panneau de limitation
            // de vitesse (réservé même s'il n'est pas affiché) et sous les bandeaux du haut (sur 2 colonnes si la place manque)
            val leftBottomDp = 96 + 88 + 8 + 70 + 14
            val leftCount = 4
            val leftNeedPx = dpPx(leftCount * 54 + (leftCount - 1) * 12)
            val leftCols = if (rootPx - navBarPx - dpPx(leftBottomDp) - leftNeedPx >= bannerBottomPx + dpPx(10)) 1 else 2
            val fabs: @Composable (Modifier, FabPart, Int) -> Unit = { mod, part, cols -> MapFabs(
                modifier = mod, part = part, columns = cols,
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
                traffic = settings.trafficOn && settings.tomtomKey.isNotBlank(),
                onTraffic = { android.widget.Toast.makeText(context, vm.toggleTraffic(), android.widget.Toast.LENGTH_SHORT).show() },
                weather = settings.weatherOn,
                onWeather = { android.widget.Toast.makeText(context, vm.toggleWeather(), android.widget.Toast.LENGTH_SHORT).show() },
                muted = !settings.voiceEnabled,
                onVolume = { showVolume = true },
                extra = if (state.screen == Screen.NAVIGATION && state.simulating) {
                    { SimFab(state.sim.factor, simPanelOpen) { simPanelOpen = !simPanelOpen; simTouch++ } }
                } else null,
            ) }
            if (navFabs) {
                fabs(Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = 14.dp, bottom = sheetDp + 22.dp), FabPart.VOLUME, 1)
                fabs(Modifier.align(Alignment.BottomStart).navigationBarsPadding().padding(start = 16.dp, bottom = leftBottomDp.dp), FabPart.MAIN, leftCols)
            } else fabs(Modifier.align(Alignment.CenterEnd).padding(end = 14.dp), FabPart.ALL, 1)
        }

        // Aperçu de l'itinéraire : bouton Trafic en haut à droite (le trafic s'affiche aussi sur la carte d'ensemble)
        if (state.screen == Screen.ROUTE_PREVIEW) {
            Column(Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(top = 12.dp, end = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                RoundFab(androidx.compose.material.icons.Icons.Filled.Traffic,
                    if (settings.trafficOn) "Masquer le trafic" else "Afficher le trafic",
                    active = settings.trafficOn && settings.tomtomKey.isNotBlank()) {
                    android.widget.Toast.makeText(context, vm.toggleTraffic(), android.widget.Toast.LENGTH_SHORT).show()
                }
                RoundFab(androidx.compose.material.icons.Icons.Filled.Cloud,
                    if (settings.weatherOn) "Couper la météo" else "Activer la météo", active = settings.weatherOn) {
                    android.widget.Toast.makeText(context, vm.toggleWeather(), android.widget.Toast.LENGTH_SHORT).show()
                }
            }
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
                    onStart = { vm.requestStart(false) },
                    onSimulate = { vm.requestStart(true) },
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
                Screen.BROWSE -> state.trackView?.let { tv ->
                    TrackViewCard(tv, onReplay = {
                        vm.replayTrack(tv.startedAt) { android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_LONG).show() }
                    }, onClose = vm::closeTrack)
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
        // Avant le départ : arrêts au choix (station, borne, aire)
        if (state.stopAsk != null) {
            val r = state.route
            val inf = r?.let { state.routeInfos[it.mode] }
            if (r != null && inf != null) StopsDialog(r, inf, onSkip = vm::skipStops, onConfirm = vm::applyStops, onDismiss = vm::dismissStops,
                prices = state.poiPrices, priceKey = settings.vehicle?.energy?.priceKey, index = state.fuelIndex)
        }
        if (showInfo && state.screen == Screen.ROUTE_PREVIEW) RouteInfoDialog(
            info = state.routeInfos[state.mode], mainRoads = state.route?.mainRoads == true,
            dangerZones = settings.dangerZones, route = state.route, vehicle = settings.vehicle, quote = state.fuelQuote,
            tollRate = settings.tollRatePerKm.toDouble(),
            onExport = { showExport = true },
            onOpenRegions = { showInfo = false; onOpenRegions() }, onDismiss = { showInfo = false },
            parkingOptions = state.parkingOptions, parking = state.parking, finalDestination = state.finalDestination?.name,
            weatherOn = settings.weatherOn, weather = state.weather, weatherLoading = state.weatherLoading, weatherError = state.weatherError,
            roadworks = if (settings.trafficOn && settings.roadworksOn && settings.tomtomKey.isNotBlank() && state.route?.mode == fr.navgps.app.routing.TravelMode.CAR)
                state.roadworks.takeIf { state.roadworksRoute === state.route } ?: emptyList() else null,
        )
        // Avant le départ, destination en ville : où se garer ?
        if (state.parkingAsk != null) ParkingDialog(
            destination = (state.finalDestination ?: state.selected)?.name ?: "la destination",
            options = state.parkingOptions, loading = state.parkingLoading,
            onChoose = vm::chooseParking, onKeep = vm::skipParking, onDismiss = vm::dismissParking,
        )
        if (showVolume) VolumeDialog(
            enabled = settings.voiceEnabled, volume = settings.voiceVolume,
            onEnabled = { on -> vm.setVoiceEnabled(on) },
            onVolume = { v -> vm.setVoiceVolume(v) },
            onTest = { vm.speakTest("Volume du guidage.") },
            onPhoneVolume = {
                val am = context.getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager
                am.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_SAME, android.media.AudioManager.FLAG_SHOW_UI)
            },
            onDismiss = { showVolume = false },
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

/**
 * Étiquettes de durée des itinéraires proposés : chacune posée sur la partie de l'itinéraire la plus éloignée
 * des autres (là où l'on voit qu'il passe ailleurs). L'itinéraire choisi a sa durée, les autres l'écart (« +6 min »).
 */
private fun routeLabels(options: List<fr.navgps.app.routing.Route>, selected: fr.navgps.app.routing.Route?): List<fr.navgps.app.map.MapController.RouteLabel> {
    val base = selected?.durationMillis ?: options.minOf { it.durationMillis }
    return options.mapIndexedNotNull { i, r ->
        if (r.points.size < 2) return@mapIndexedNotNull null
        val total = r.cumulative.last()
        var best: LatLon? = null; var bestD = -1.0
        for (k in 1..39) {
            val p = fr.navgps.app.core.Geo.pointAt(r.points, r.cumulative, total * k / 40.0)
            val d = options.filter { it !== r && it.points.size >= 2 }
                .minOfOrNull { o -> fr.navgps.app.core.Geo.project(p, o.points, o.cumulative)?.offsetMeters ?: Double.MAX_VALUE } ?: 0.0
            if (d > bestD) { bestD = d; best = p }
        }
        val sel = r === selected
        val diff = (r.durationMillis - base) / 60_000
        val text = if (sel || diff == 0L) fr.navgps.app.navigation.Format.durationShort(r.durationMillis)
            else "${fr.navgps.app.navigation.Format.durationShort(r.durationMillis)}\n${if (diff > 0) "+" else "−"}${kotlin.math.abs(diff)} min"
        fr.navgps.app.map.MapController.RouteLabel(best!!, text, sel, i)
    }
}

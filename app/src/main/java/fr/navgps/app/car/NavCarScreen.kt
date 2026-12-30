package fr.navgps.app.car

import androidx.car.app.AppManager
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.Alert
import androidx.car.app.model.AlertCallback
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.CarText
import androidx.car.app.model.DateTimeWithZone
import androidx.car.app.model.Distance
import androidx.car.app.model.Template
import androidx.car.app.navigation.NavigationManager
import androidx.car.app.navigation.NavigationManagerCallback
import androidx.car.app.navigation.model.Lane
import androidx.car.app.navigation.model.LaneDirection
import androidx.car.app.navigation.model.Maneuver
import androidx.car.app.navigation.model.MessageInfo
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.navigation.model.RoutingInfo
import androidx.car.app.navigation.model.Step
import androidx.car.app.navigation.model.TravelEstimate
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import fr.navgps.app.NavGpsApp
import fr.navgps.app.navigation.NavProgress
import fr.navgps.app.routing.ManeuverType
import fr.navgps.app.ui.map.OffRouteChoice
import fr.navgps.app.ui.map.Screen as AppScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.TimeZone

/** Écran principal sur la voiture : carte, et pendant le guidage la manœuvre, la distance, les voies et l'arrivée. */
class NavCarScreen(carContext: CarContext, private val app: NavGpsApp, private val surface: CarMapSurface) : Screen(carContext) {
    private val vm = app.mapViewModel
    private val navManager = carContext.getCarService(NavigationManager::class.java)
    private var navStarted = false
    private var alertShownFor: OffRouteChoice? = null

    init {
        navManager.setNavigationManagerCallback(object : NavigationManagerCallback {
            override fun onStopNavigation() { vm.stopNavigation() }
            override fun onAutoDriveEnabled() {}
        })
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onCreate(owner: LifecycleOwner) {
                // Mise à jour de l'écran : à chaque changement utile, au plus une fois par seconde
                lifecycleScope.launch {
                    vm.state.map { st ->
                        listOf(st.screen, st.nav?.nextManeuver, (st.nav?.distanceToNextManeuver ?: 0.0).toInt() / 10,
                            (st.nav?.remainingMillis ?: 0L) / 30_000, st.rerouting, st.arrived, st.offRoute, st.following)
                    }.distinctUntilChanged().collect {
                        syncNavigationState()
                        invalidate()
                        delay(1000)
                    }
                }
            }
            override fun onDestroy(owner: LifecycleOwner) {
                if (navStarted) runCatching { navManager.navigationEnded() }
                navStarted = false
            }
        })
    }

    private fun syncNavigationState() {
        val nav = vm.state.value.screen == AppScreen.NAVIGATION
        if (nav && !navStarted) { navStarted = runCatching { navManager.navigationStarted() }.isSuccess }
        else if (!nav && navStarted) { runCatching { navManager.navigationEnded() }; navStarted = false }
        // Autre chemin : le choix s'affiche aussi sur la voiture (sans réponse, le téléphone choisit seul après 20 s)
        val off = vm.state.value.offRoute
        if (off != null && off !== alertShownFor && carContext.carAppApiLevel >= 5) {
            alertShownFor = off
            runCatching { showOffRouteAlert(off) }
        }
    }

    private fun showOffRouteAlert(c: OffRouteChoice) {
        val back = if (c.reorient) "Itinéraire prévu" else "Revenir"
        val fresh = if (c.reorient) "Ma direction" else "Nouveau"
        val alert = Alert.Builder(1, CarText.create(if (c.reorient) "Vous suivez un autre chemin ?" else "Erreur de route"), OffRouteChoice.AUTO_MS)
            .setSubtitle(CarText.create("Sans choix : ${if (c.reorient) "votre direction" else "le plus rapide"}"))
            .addAction(Action.Builder().setTitle(back).setOnClickListener { vm.chooseOffRoute(0) }.build())
            .addAction(Action.Builder().setTitle(fresh).setOnClickListener { vm.chooseOffRoute(1) }.build())
            .setCallback(object : AlertCallback {
                override fun onCancel(reason: Int) {}
                override fun onDismiss() {}
            })
            .build()
        carContext.getCarService(AppManager::class.java).showAlert(alert)
    }

    override fun onGetTemplate(): Template {
        val st = vm.state.value
        val b = NavigationTemplate.Builder()
        val navigating = st.screen == AppScreen.NAVIGATION
        val actions = ActionStrip.Builder()
        if (navigating) {
            actions.addAction(Action.Builder().setTitle("Arrêter").setOnClickListener { vm.stopNavigation() }.build())
        } else {
            actions.addAction(Action.Builder().setTitle("Destinations").setOnClickListener {
                screenManager.push(DestinationsScreen(carContext, app))
            }.build())
        }
        b.setActionStrip(actions.build())
        // Boutons sur la carte : déplacer, zoom, recentrer
        val mapActions = ActionStrip.Builder().addAction(Action.PAN)
            .addAction(Action.Builder().setIcon(CarIcon.Builder(CarGlyphs.zoom(true)).build()).setOnClickListener { surface.zoomBy(1.0) }.build())
            .addAction(Action.Builder().setIcon(CarIcon.Builder(CarGlyphs.zoom(false)).build()).setOnClickListener { surface.zoomBy(-1.0) }.build())
        if (!st.following) mapActions.addAction(Action.Builder().setIcon(CarIcon.Builder(CarGlyphs.recenter()).build())
            .setOnClickListener { vm.setFollowing(true) }.build())
        b.setMapActionStrip(mapActions.build())
        val nav = st.nav
        if (navigating) {
            when {
                st.arrived -> b.setNavigationInfo(MessageInfo.Builder("Vous êtes arrivé").setText(st.selected?.name.orEmpty()).build())
                st.rerouting || nav == null -> b.setNavigationInfo(RoutingInfo.Builder().setLoading(true).build())
                else -> {
                    routing(nav)?.let { b.setNavigationInfo(it) }
                    val etaMs = System.currentTimeMillis() + nav.remainingMillis
                    b.setDestinationTravelEstimate(TravelEstimate.Builder(distance(nav.remainingMeters), DateTimeWithZone.create(etaMs, TimeZone.getDefault()))
                        .setRemainingTimeSeconds((nav.remainingMillis / 1000).coerceAtLeast(0))
                        .setRemainingTimeColor(CarColor.GREEN).build())
                }
            }
        }
        return b.build()
    }

    private fun routing(nav: NavProgress): RoutingInfo? {
        val m = nav.nextManeuver ?: return null
        val cue = m.text.ifBlank { m.streetName }.ifBlank { "Continuez" }
        val step = Step.Builder(cue).setManeuver(carManeuver(m)).apply {
            if (m.streetName.isNotBlank()) setRoad(m.streetName)
            val lanes = m.lanes
            if (!lanes.isNullOrEmpty() && nav.distanceToNextManeuver < 2_000) {
                lanes.forEach { l ->
                    val lb = Lane.Builder()
                    l.indications.ifEmpty { listOf("through") }.forEach { lb.addDirection(LaneDirection.create(laneShape(it), l.active)) }
                    addLane(lb.build())
                }
                setLanesImage(CarIcon.Builder(CarGlyphs.lanes(lanes)).build())
            }
        }.build()
        val ri = RoutingInfo.Builder().setCurrentStep(step, distance(nav.distanceToNextManeuver))
        nav.thenManeuver?.let { t -> ri.setNextStep(Step.Builder(t.text.ifBlank { t.streetName }.ifBlank { "Puis" }).setManeuver(carManeuver(t)).build()) }
        return ri.build()
    }

    private fun carManeuver(m: fr.navgps.app.routing.Maneuver): Maneuver {
        val type = when (m.type) {
            ManeuverType.DEPART -> Maneuver.TYPE_DEPART
            ManeuverType.CONTINUE -> Maneuver.TYPE_STRAIGHT
            ManeuverType.SLIGHT_LEFT -> Maneuver.TYPE_TURN_SLIGHT_LEFT
            ManeuverType.LEFT -> Maneuver.TYPE_TURN_NORMAL_LEFT
            ManeuverType.SHARP_LEFT -> Maneuver.TYPE_TURN_SHARP_LEFT
            ManeuverType.SLIGHT_RIGHT -> Maneuver.TYPE_TURN_SLIGHT_RIGHT
            ManeuverType.RIGHT -> Maneuver.TYPE_TURN_NORMAL_RIGHT
            ManeuverType.SHARP_RIGHT -> Maneuver.TYPE_TURN_SHARP_RIGHT
            ManeuverType.KEEP_LEFT -> Maneuver.TYPE_KEEP_LEFT
            ManeuverType.KEEP_RIGHT -> Maneuver.TYPE_KEEP_RIGHT
            ManeuverType.EXIT_LEFT -> Maneuver.TYPE_OFF_RAMP_NORMAL_LEFT
            ManeuverType.EXIT_RIGHT -> Maneuver.TYPE_OFF_RAMP_NORMAL_RIGHT
            ManeuverType.UTURN -> Maneuver.TYPE_U_TURN_LEFT
            ManeuverType.ROUNDABOUT -> Maneuver.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CCW
            ManeuverType.LEAVE_ROUNDABOUT -> Maneuver.TYPE_ROUNDABOUT_EXIT_CCW
            ManeuverType.ARRIVE -> Maneuver.TYPE_DESTINATION
            ManeuverType.VIA -> Maneuver.TYPE_DESTINATION
        }
        val b = Maneuver.Builder(type).setIcon(CarIcon.Builder(CarGlyphs.maneuver(m.type, m.turnAngle)).build())
        if (type == Maneuver.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CCW) b.setRoundaboutExitNumber(m.exitNumber.coerceAtLeast(1))
        return b.build()
    }

    private fun laneShape(ind: String): Int = when (ind.trim()) {
        "left" -> LaneDirection.SHAPE_NORMAL_LEFT
        "slight_left", "merge_to_left" -> LaneDirection.SHAPE_SLIGHT_LEFT
        "sharp_left" -> LaneDirection.SHAPE_SHARP_LEFT
        "right" -> LaneDirection.SHAPE_NORMAL_RIGHT
        "slight_right", "merge_to_right" -> LaneDirection.SHAPE_SLIGHT_RIGHT
        "sharp_right" -> LaneDirection.SHAPE_SHARP_RIGHT
        "reverse" -> LaneDirection.SHAPE_U_TURN_LEFT
        "through", "none", "" -> LaneDirection.SHAPE_STRAIGHT
        else -> LaneDirection.SHAPE_UNKNOWN
    }

    private fun distance(meters: Double): Distance = meters.coerceAtLeast(0.0).let { m -> when {
        m >= 10_000 -> Distance.create(m / 1000, Distance.UNIT_KILOMETERS)
        m >= 1_000 -> Distance.create(m / 1000, Distance.UNIT_KILOMETERS_P1)
        m >= 300 -> Distance.create((m / 50).toInt() * 50.0, Distance.UNIT_METERS)
        else -> Distance.create((m / 10).toInt() * 10.0, Distance.UNIT_METERS)
    } }

    fun toast(msg: String) = CarToast.makeText(carContext, msg, CarToast.LENGTH_LONG).show()
}

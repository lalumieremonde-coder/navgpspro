package fr.navgps.app.car

import android.app.Presentation
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import androidx.car.app.CarContext
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import fr.navgps.app.NavGpsApp
import fr.navgps.app.map.MapController
import fr.navgps.app.map.MapStyleFactory
import fr.navgps.app.routing.TravelMode
import fr.navgps.app.ui.map.Screen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import kotlin.math.ln

/**
 * Carte sur l'écran de la voiture : la même carte MapLibre que sur le téléphone (styles, itinéraire,
 * voiture, caméra de navigation), dessinée dans la surface fournie par Android Auto via un écran virtuel.
 */
class CarMapSurface(private val carContext: CarContext, private val app: NavGpsApp) : SurfaceCallback {
    private val vm = app.mapViewModel
    private var display: VirtualDisplay? = null
    private var presentation: Presentation? = null
    private var mapView: MapView? = null
    private var map: MapLibreMap? = null
    private var controller: MapController? = null
    private var scope: CoroutineScope? = null
    private var visible: Rect? = null
    private var height = 0

    override fun onSurfaceAvailable(container: SurfaceContainer) {
        val surface = container.surface ?: return
        release()
        runCatching {
            height = container.height
            val vd = carContext.getSystemService(DisplayManager::class.java)
                .createVirtualDisplay("NavGPS-voiture", container.width, container.height, container.dpi, surface, 0)
            display = vd
            val pres = Presentation(carContext, vd.display)
            presentation = pres
            val mv = MapView(pres.context)
            mapView = mv
            mv.onCreate(null)
            pres.setContentView(mv)
            pres.show()
            mv.onStart(); mv.onResume()
            mv.getMapAsync { m -> if (mapView === mv) onMap(pres, mv, m) }
        }.onFailure { fr.navgps.app.CrashReporter.recordNonFatal(app, it); release() }
    }

    private fun onMap(pres: Presentation, mv: MapView, m: MapLibreMap) {
        map = m
        m.uiSettings.isAttributionEnabled = false; m.uiSettings.isLogoEnabled = false; m.uiSettings.isCompassEnabled = false
        val c = MapController(pres.context, m, viewHeight = { mv.height })
        controller = c
        applyInsets()
        val sc = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scope = sc
        // Style : cartes installées, bâtiments 3D, carte sombre (réglage ou mode nuit de la voiture)
        sc.launch {
            combine(vm.regions, vm.settings) { r, s -> Triple(r, s.buildings3d, s.mapDark || carContext.isDarkMode) }
                .distinctUntilChanged().collect { (regions, b3d, dark) ->
                    c.darkMap = dark
                    c.applyStyle(MapStyleFactory.build(pres.context, regions, b3d, dark)) {
                        c.setCarIcon(vm.settings.value.carIcon)
                        c.setPedestrian(vm.state.value.mode != TravelMode.CAR)
                        refresh(c)
                    }
                }
        }
        sc.launch { vm.settings.collect { s -> c.pitch3d = s.map3d; c.autoZoom = s.autoZoom; c.northUp = s.northUp; c.setCarIcon(s.carIcon) } }
        sc.launch { vm.state.map { it.location to it.bearing }.distinctUntilChanged().collect { refreshPosition(c) } }
        sc.launch {
            vm.state.map { st ->
                when (st.screen) {
                    Screen.NAVIGATION -> st.nav?.remainingLine ?: st.route?.points
                    Screen.ROUTE_PREVIEW -> st.route?.points
                    else -> null
                }
            }.distinctUntilChanged { a, b -> a === b }.collect { c.showRoute(it) }
        }
        sc.launch {
            vm.state.map { it.screen }.distinctUntilChanged().collect { s ->
                if (s == Screen.NAVIGATION) c.startNavigationCamera() else if (c.navigating) c.stopNavigationCamera()
            }
        }
        sc.launch {
            vm.state.map { it.following }.distinctUntilChanged().collect { f -> c.navFollow = f; if (f) c.recenter() }
        }
        sc.launch { vm.state.map { it.mode }.distinctUntilChanged().collect { c.setPedestrian(it != TravelMode.CAR) } }
    }

    private fun refreshPosition(c: MapController) {
        val st = vm.state.value
        c.speedKmh = st.speedKmh
        st.location?.let { c.updatePosition(it, st.bearing, st.posAnimMs) }
    }

    private fun refresh(c: MapController) {
        refreshPosition(c)
        val st = vm.state.value
        if (st.screen == Screen.NAVIGATION) c.startNavigationCamera()
        c.showRoute(if (st.screen == Screen.NAVIGATION) st.nav?.remainingLine ?: st.route?.points else st.route?.points?.takeIf { st.screen == Screen.ROUTE_PREVIEW })
    }

    /** Voiture placée en bas de la partie visible (au-dessus des boutons de la voiture). */
    private fun applyInsets() {
        val c = controller ?: return
        val v = visible
        c.navBottomPx = if (v != null && height > 0) (height - v.bottom).coerceAtLeast(0) + (v.height() * 0.18f).toInt() else 0
    }

    override fun onVisibleAreaChanged(visibleArea: Rect) {
        if (visibleArea.isEmpty) return
        visible = visibleArea
        applyInsets()
    }

    override fun onStableAreaChanged(stableArea: Rect) {}

    override fun onScroll(distanceX: Float, distanceY: Float) {
        val m = map ?: return
        vm.setFollowing(false)
        m.scrollBy(-distanceX, -distanceY, 0)
    }

    override fun onScale(focusX: Float, focusY: Float, scaleFactor: Float) {
        val m = map ?: return
        if (!scaleFactor.isFinite() || scaleFactor <= 0f) return
        zoomBy(ln(scaleFactor.toDouble()) / ln(2.0))
    }

    fun zoomBy(delta: Double) {
        val m = map ?: return
        vm.setFollowing(false)
        m.animateCamera(CameraUpdateFactory.zoomBy(delta), 300)
    }

    override fun onSurfaceDestroyed(container: SurfaceContainer) = release()

    fun release() {
        scope?.cancel(); scope = null
        runCatching { controller?.release() }; controller = null
        map = null
        mapView?.let { mv -> runCatching { mv.onPause(); mv.onStop(); mv.onDestroy() } }
        mapView = null
        runCatching { presentation?.dismiss() }; presentation = null
        runCatching { display?.release() }; display = null
    }
}

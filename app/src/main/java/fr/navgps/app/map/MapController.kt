package fr.navgps.app.map

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.PointF
import android.view.animation.LinearInterpolator
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import fr.navgps.app.core.Geo
import fr.navgps.app.core.LatLon
import fr.navgps.app.search.Place
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory as PF
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/**
 * Pilote la carte MapLibre : itinéraire lumineux, marqueur véhicule animé,
 * destination, résultats de recherche et caméra de navigation 3D.
 */
class MapController(
    private val context: Context,
    val map: MapLibreMap,
    private val viewHeight: () -> Int,
) {

    private var style: Style? = null
    private var carIcon: CarIcon = CarIcon.CYAN_SEDAN
    private var pedestrian = false

    private var shownPos: LatLon? = null
    private var shownBearing = 0.0
    private var animator: ValueAnimator? = null
    private var pulse: ValueAnimator? = null

    /**
     * Vrai une fois la carte détruite (écran quitté). Toute action sur une carte détruite fait planter
     * le moteur natif : c'était la cause des redémarrages en ouvrant les Réglages ou les Cartes.
     */
    @Volatile private var released = false

    /** La caméra suit la position (désactivé quand l'utilisateur déplace la carte). */
    var follow = true
    /**
     * Suivi pendant la navigation, piloté uniquement par l'utilisateur (geste = libre,
     * bouton Recentrer = suivi). Les vues d'ensemble et les « voler vers » de l'aperçu ne le
     * modifient pas : la voiture reste fixe à l'écran dès le premier lancement.
     */
    var navFollow = true
    /** Hors navigation : carte tournée dans le sens de la marche (sinon nord en haut). */
    var headingUp = false
    /** La caméra ne suit plus la position (geste, vue d'ensemble, « voler vers ») : le bouton doit le montrer. */
    var onFollowLost: (() -> Unit)? = null
    /** Zoom automatique selon la vitesse ; vitesse actuelle (km/h). */
    var autoZoom = true
    var speedKmh = 0
    /** Nord en haut pendant la navigation. */
    var northUp = false
    private var smoothZoom = 16.8
    private val camFollow get() = if (navigating) navFollow else follow
    var navigating = false
    var pitch3d = true

    var onUserMovedMap: (() -> Unit)? = null
    var onMapLongPress: ((LatLon) -> Unit)? = null
    var onFeatureTap: ((name: String, LatLon) -> Unit)? = null
    /** Toucher un itinéraire alternatif (ou son étiquette) sur la carte : son numéro d'option. */
    var onAlternativeTap: ((Int) -> Unit)? = null

    init {
        map.uiSettings.apply {
            isAttributionEnabled = true
            isLogoEnabled = false
            isCompassEnabled = true
            setCompassMargins(0, 260, 32, 0)
            isRotateGesturesEnabled = true
            isTiltGesturesEnabled = true
        }
        map.setMinZoomPreference(3.0)
        map.setMaxZoomPreference(20.0)
        map.addOnCameraMoveStartedListener { reason ->
            if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) {
                follow = false
                navFollow = false
                onUserMovedMap?.invoke()
                onFollowLost?.invoke()
            }
        }
        map.addOnMapLongClickListener { ll ->
            onMapLongPress?.invoke(LatLon(ll.latitude, ll.longitude)); true
        }
        map.addOnMapClickListener { ll ->
            val pt = map.projection.toScreenLocation(ll)
            val box = android.graphics.RectF(pt.x - 24, pt.y - 24, pt.x + 24, pt.y + 24)
            // Un autre itinéraire proposé : on le choisit (comme sur Maps)
            if (style?.getLayer(L_ALT) != null) {
                val alt = map.queryRenderedFeatures(box, L_ALT_LABEL, L_ALT).firstOrNull { it.hasProperty("idx") }
                val idx = alt?.getNumberProperty("idx")?.toInt() ?: -1
                if (idx >= 0 && onAlternativeTap != null) { onAlternativeTap?.invoke(idx); return@addOnMapClickListener true }
            }
            val ids = style?.layers?.map { it.id }?.filter { it.startsWith("poi-") || it.startsWith("place-") || it == L_RESULTS }
                ?.toTypedArray() ?: emptyArray()
            val f = if (ids.isEmpty()) null else map.queryRenderedFeatures(box, *ids).firstOrNull()
            val name = f?.let { it.getStringProperty("name:fr") ?: it.getStringProperty("name") ?: it.getStringProperty("title") }
            val geom = f?.geometry() as? Point
            if (name != null) {
                onFeatureTap?.invoke(name, geom?.let { LatLon(it.latitude(), it.longitude()) } ?: LatLon(ll.latitude, ll.longitude))
                true
            } else false
        }
    }

    fun applyStyle(json: String, onReady: () -> Unit = {}) {
        if (released) return
        map.setStyle(Style.Builder().fromJson(json)) { s ->
            if (released) return@setStyle
            style = s
            installOverlay(s)
            runCatching { installTraffic(s) }
            shownPos?.let { updateMarkerSource(it, shownBearing) }
            onReady()
        }
    }

    /** Thème de la carte : couleurs de l'itinéraire adaptées au fond clair ou sombre. */
    var darkMap = false

    /** Clé TomTom quand le trafic est affiché, sinon null. */
    private var trafficKey: String? = null

    /** Affiche (clé) ou retire (null) les couleurs du trafic en temps réel (tuiles TomTom Traffic Flow). */
    fun setTraffic(key: String?) {
        if (released || key == trafficKey) return
        trafficKey = key
        style?.let { runCatching { installTraffic(it) } }
    }

    private fun installTraffic(s: Style) {
        s.getLayer(L_TRAFFIC)?.let { s.removeLayer(it) }
        s.getLayer(L_TRAFFIC_JAM)?.let { s.removeLayer(it) }
        s.getSource(S_TRAFFIC)?.let { s.removeSource(it) }
        val key = trafficKey?.takeIf { it.isNotBlank() } ?: return
        val enc = java.net.URLEncoder.encode(fr.navgps.app.routing.TrafficCheck.cleanKey(key), "UTF-8")
        // Tuiles vectorielles TomTom : de fines lignes colorées le long des routes (nettes à tous les zooms)
        val ts = org.maplibre.android.style.sources.TileSet("2.2.0",
            "https://api.tomtom.com/maps/orbis/traffic/flow/vector/tile/{z}/{x}/{y}?apiVersion=2&key=$enc")
        ts.minZoom = 0f; ts.maxZoom = 18f
        s.addSource(org.maplibre.android.style.sources.VectorSource(S_TRAFFIC, ts))
        val speed = Expression.toNumber(Expression.get("relative_speed"))
        val color = Expression.switchCase(
            Expression.has("road_closure"), Expression.literal("#7A0A0A"),
            Expression.lt(speed, Expression.literal(0.4)), Expression.literal("#E53935"),   // bouché
            Expression.lt(speed, Expression.literal(0.75)), Expression.literal("#FB8C00"),  // ralenti
            Expression.literal("#2EB872"),                                                  // fluide
        )
        val layer = LineLayer(L_TRAFFIC, S_TRAFFIC).withProperties(
            PF.lineColor(color),
            PF.lineWidth(Expression.interpolate(Expression.linear(), Expression.zoom(),
                Expression.stop(4, 0.8f), Expression.stop(8, 1.2f), Expression.stop(13, 2.5f), Expression.stop(17, 4.5f), Expression.stop(20, 7f))),
            // Chaque sens de circulation de son côté de la route
            PF.lineOffset(Expression.interpolate(Expression.linear(), Expression.zoom(),
                Expression.stop(12, 0.8f), Expression.stop(17, 3f), Expression.stop(20, 5f))),
            PF.lineOpacity(0.9f), PF.lineCap(Property.LINE_CAP_ROUND), PF.lineJoin(Property.LINE_JOIN_ROUND),
        )
        layer.sourceLayer = "Traffic flow"
        // Sous l'itinéraire (et les noms), au-dessus des routes. Visible à tous les zooms :
        // vue d'ensemble d'un long trajet comprise (TomTom n'y envoie que les grands axes).
        when {
            s.getLayer(L_ALT_CASE) != null -> s.addLayerBelow(layer, L_ALT_CASE)
            s.getLayer("label-first") != null -> s.addLayerBelow(layer, "label-first")
            else -> s.addLayer(layer)
        }
        // Ralentissements et bouchons redessinés PAR-DESSUS l'itinéraire, sinon la ligne bleue
        // du trajet les cache : on voit ainsi l'état du trafic sur tout le parcours avant de partir.
        val jam = LineLayer(L_TRAFFIC_JAM, S_TRAFFIC).withProperties(
            PF.lineColor(color),
            PF.lineWidth(Expression.interpolate(Expression.linear(), Expression.zoom(),
                Expression.stop(4, 2.5f), Expression.stop(8, 3.5f), Expression.stop(13, 5f), Expression.stop(17, 7f), Expression.stop(20, 10f))),
            PF.lineOffset(Expression.interpolate(Expression.linear(), Expression.zoom(),
                Expression.stop(12, 0f), Expression.stop(17, 3f), Expression.stop(20, 5f))),
            PF.lineOpacity(0.95f), PF.lineCap(Property.LINE_CAP_ROUND), PF.lineJoin(Property.LINE_JOIN_ROUND),
        )
        jam.sourceLayer = "Traffic flow"
        jam.setFilter(Expression.any(
            Expression.has("road_closure"),
            Expression.all(Expression.has("relative_speed"), Expression.lt(speed, Expression.literal(0.75))),
        ))
        runCatching {
            when {
                s.getLayer(L_ALT_LABEL) != null -> s.addLayerBelow(jam, L_ALT_LABEL)
                s.getLayer("label-first") != null -> s.addLayerBelow(jam, "label-first")
                else -> s.addLayer(jam)
            }
        }
    }

    private fun installOverlay(s: Style) {
        val d = darkMap
        CarIcon.entries.forEach { icon ->
            ContextCompat.getDrawable(context, icon.res)?.let { d ->
                s.addImage(icon.name, d.toBitmap(d.intrinsicWidth, d.intrinsicHeight))
            }
        }
        s.addSource(GeoJsonSource(S_ROUTE))
        s.addSource(GeoJsonSource(S_ALT))
        s.addSource(GeoJsonSource(S_LABELS))
        s.addSource(GeoJsonSource(S_POS))
        s.addSource(GeoJsonSource(S_DEST))
        s.addSource(GeoJsonSource(S_RESULTS))
        s.addSource(GeoJsonSource(S_STOPS))
        s.addSource(GeoJsonSource(S_SIGNALS))
        s.addImage(IMG_SIGNAL, signalBitmap())
        s.addSource(GeoJsonSource(S_WORKS))
        s.addSource(GeoJsonSource(S_TRACK))
        s.addImage(IMG_WORKS, RoadworksIcon.bitmap((30 * context.resources.displayMetrics.density).toInt()))

        val below = if (s.getLayer("label-first") != null) "label-first" else null
        fun addBelow(l: org.maplibre.android.style.layers.Layer) =
            if (below != null) s.addLayerBelow(l, below) else s.addLayer(l)

        val w = { base: Float ->
            Expression.interpolate(
                Expression.exponential(1.5f), Expression.zoom(),
                Expression.stop(10, base * 0.5f), Expression.stop(15, base), Expression.stop(19, base * 3.2f),
            )
        }
        // Autres itinéraires proposés : gris-bleu avec un liseré, sous l'itinéraire choisi (bleu vif)
        addBelow(LineLayer(L_ALT_CASE, S_ALT).withProperties(
            PF.lineColor(if (d) "#1E2F4F" else "#6F82A3"), PF.lineWidth(w(9f)),
            PF.lineCap(Property.LINE_CAP_ROUND), PF.lineJoin(Property.LINE_JOIN_ROUND)))
        addBelow(LineLayer(L_ALT, S_ALT).withProperties(
            PF.lineColor(if (d) "#5B7BB0" else "#B5C6E0"), PF.lineWidth(w(6f)),
            PF.lineCap(Property.LINE_CAP_ROUND), PF.lineJoin(Property.LINE_JOIN_ROUND)))
        addBelow(LineLayer(L_ROUTE_GLOW, S_ROUTE).withProperties(
            PF.lineColor(if (d) "#22D3EE" else "#4C8DF6"), PF.lineWidth(w(18f)), PF.lineBlur(10f), PF.lineOpacity(if (d) 0.55f else 0.3f),
            PF.lineCap(Property.LINE_CAP_ROUND), PF.lineJoin(Property.LINE_JOIN_ROUND)))
        addBelow(LineLayer(L_ROUTE_CASE, S_ROUTE).withProperties(
            PF.lineColor(if (d) "#0A4C8C" else "#174EA6"), PF.lineWidth(w(10f)),
            PF.lineCap(Property.LINE_CAP_ROUND), PF.lineJoin(Property.LINE_JOIN_ROUND)))
        addBelow(LineLayer(L_ROUTE, S_ROUTE).withProperties(
            PF.lineColor(if (d) "#38C8FF" else "#1A73E8"), PF.lineWidth(w(6.5f)),
            PF.lineCap(Property.LINE_CAP_ROUND), PF.lineJoin(Property.LINE_JOIN_ROUND)))
        addBelow(LineLayer(L_ROUTE_CORE, S_ROUTE).withProperties(
            PF.lineColor(if (d) "#E0FBFF" else "#8AB4F8"), PF.lineWidth(w(1.6f)), PF.lineOpacity(0.85f),
            PF.lineCap(Property.LINE_CAP_ROUND), PF.lineJoin(Property.LINE_JOIN_ROUND)))

        // Trajet GPS réellement parcouru (Mes trajets) : orange, par-dessus l'itinéraire prévu
        addBelow(LineLayer(L_TRACK_CASE, S_TRACK).withProperties(
            PF.lineColor("#7A3200"), PF.lineWidth(w(8f)), PF.lineCap(Property.LINE_CAP_ROUND), PF.lineJoin(Property.LINE_JOIN_ROUND)))
        addBelow(LineLayer(L_TRACK, S_TRACK).withProperties(
            PF.lineColor("#FF8A1F"), PF.lineWidth(w(5f)), PF.lineCap(Property.LINE_CAP_ROUND), PF.lineJoin(Property.LINE_JOIN_ROUND)))

        // Étiquettes de durée sur chaque itinéraire (« 1 h 05 », « +6 min »)
        s.addLayer(SymbolLayer(L_ALT_LABEL, S_LABELS).withProperties(
            PF.textField(Expression.get("label")), PF.textFont(arrayOf("NotoSans-Bold")), PF.textSize(13f),
            PF.textColor(Expression.match(Expression.get("sel"), Expression.literal(1), Expression.color(android.graphics.Color.WHITE),
                Expression.color(if (d) android.graphics.Color.WHITE else android.graphics.Color.parseColor("#1F2A44")))),
            PF.textHaloColor(Expression.match(Expression.get("sel"), Expression.literal(1), Expression.color(android.graphics.Color.parseColor("#1A73E8")),
                Expression.color(if (d) android.graphics.Color.parseColor("#3B4B6B") else android.graphics.Color.WHITE))),
            PF.textHaloWidth(4f), PF.textAllowOverlap(true), PF.textIgnorePlacement(true),
            PF.symbolSortKey(Expression.get("sel"))))

        // Résultats de recherche / POI
        s.addLayer(CircleLayer(L_RESULTS, S_RESULTS).withProperties(
            PF.circleColor("#FF9F43"), PF.circleRadius(7f),
            PF.circleStrokeColor("#FFFFFF"), PF.circleStrokeWidth(2f)))
        s.addLayer(SymbolLayer(L_RESULTS_LABEL, S_RESULTS).withProperties(
            PF.textField(Expression.get("title")), PF.textFont(arrayOf("NotoSans-Bold")), PF.textSize(12f),
            PF.textOffset(arrayOf(0f, 1.3f)), PF.textAnchor(Property.TEXT_ANCHOR_TOP),
            PF.textColor(if (d) "#FFD3A3" else "#9A3412"), PF.textHaloColor(if (d) "#081127" else "#FFFFFF"), PF.textHaloWidth(1.5f), PF.textOptional(true)))

        // Feux tricolores de l'itinéraire (repères, comme sur Maps), visibles en vue rapprochée
        s.addLayer(SymbolLayer(L_SIGNALS, S_SIGNALS).withProperties(
            PF.iconImage(IMG_SIGNAL), PF.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
            PF.iconSize(Expression.interpolate(Expression.linear(), Expression.zoom(),
                Expression.stop(13, 0.55f), Expression.stop(16, 0.85f), Expression.stop(18, 1.1f))),
            PF.iconAllowOverlap(true), PF.iconIgnorePlacement(true)).apply { minZoom = 13f })

        // Travaux (TomTom, trafic activé) : panneau jaune et noir, visible dès la vue d'ensemble
        s.addLayer(SymbolLayer(L_WORKS, S_WORKS).withProperties(
            PF.iconImage(IMG_WORKS), PF.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
            PF.iconSize(Expression.interpolate(Expression.linear(), Expression.zoom(),
                Expression.stop(6, 0.6f), Expression.stop(12, 0.85f), Expression.stop(16, 1.1f))),
            PF.iconAllowOverlap(true), PF.iconIgnorePlacement(true)))

        // Étapes : pastilles numérotées
        s.addLayer(CircleLayer(L_STOPS, S_STOPS).withProperties(
            PF.circleColor("#F97316"), PF.circleRadius(11f), PF.circleStrokeColor("#FFFFFF"), PF.circleStrokeWidth(2.5f)))
        s.addLayer(SymbolLayer(L_STOPS_LABEL, S_STOPS).withProperties(
            PF.textField(Expression.get("n")), PF.textFont(arrayOf("NotoSans-Bold")), PF.textSize(12f),
            PF.textColor("#FFFFFF"), PF.textAllowOverlap(true), PF.textIgnorePlacement(true)))

        // Destination : halo orangé + point
        s.addLayer(CircleLayer(L_DEST_HALO, S_DEST).withProperties(
            PF.circleColor("#FF9F43"), PF.circleRadius(18f), PF.circleOpacity(0.25f), PF.circleBlur(0.6f)))
        s.addLayer(CircleLayer(L_DEST, S_DEST).withProperties(
            PF.circleColor("#FF9F43"), PF.circleRadius(8f), PF.circleStrokeColor("#FFFFFF"), PF.circleStrokeWidth(3f)))

        // Position : halo pulsé + véhicule orienté (aligné sur la carte, à plat en 3D)
        s.addLayer(CircleLayer(L_POS_HALO, S_POS).withProperties(
            PF.circleColor("#22D3EE"), PF.circleRadius(22f), PF.circleOpacity(0.18f), PF.circleBlur(0.5f),
            PF.circlePitchAlignment(Property.CIRCLE_PITCH_ALIGNMENT_MAP)))
        s.addLayer(CircleLayer(L_POS_DOT, S_POS).withProperties(
            PF.circleColor("#2E9BFF"), PF.circleRadius(8f), PF.circleStrokeColor("#FFFFFF"), PF.circleStrokeWidth(3f),
            PF.circlePitchAlignment(Property.CIRCLE_PITCH_ALIGNMENT_MAP),
            PF.visibility(if (pedestrian) Property.VISIBLE else Property.NONE)))
        s.addLayer(SymbolLayer(L_POS_CAR, S_POS).withProperties(
            PF.iconImage(carIcon.name),
            PF.iconRotate(Expression.get("bearing")),
            PF.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
            PF.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_MAP),
            PF.iconSize(Expression.interpolate(Expression.linear(), Expression.zoom(),
                Expression.stop(10, 0.35f), Expression.stop(16, 0.5f), Expression.stop(19, 0.8f))),
            PF.iconAllowOverlap(true), PF.iconIgnorePlacement(true),
            PF.visibility(if (pedestrian) Property.NONE else Property.VISIBLE)))
        startPulse()
    }

    private fun startPulse() {
        pulse?.cancel()
        pulse = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1800
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener { a ->
                if (released) { a.cancel(); return@addUpdateListener }
                val t = a.animatedValue as Float
                style?.getLayer(L_POS_HALO)?.setProperties(
                    PF.circleRadius(14f + 22f * t), PF.circleOpacity(0.32f * (1 - t)))
            }
            start()
        }
    }

    fun setCarIcon(icon: CarIcon) {
        carIcon = icon
        style?.getLayer(L_POS_CAR)?.setProperties(PF.iconImage(icon.name))
    }

    fun setPedestrian(p: Boolean) {
        pedestrian = p
        style?.getLayer(L_POS_CAR)?.setProperties(PF.visibility(if (p) Property.NONE else Property.VISIBLE))
        style?.getLayer(L_POS_DOT)?.setProperties(PF.visibility(if (p) Property.VISIBLE else Property.NONE))
    }

    /** Déplace le marqueur en douceur vers la nouvelle position (interpolation ~1 s). */
    fun updatePosition(p: LatLon, bearing: Double, durationMs: Long = 950) {
        if (released) return
        val from = shownPos
        val fromBearing = shownBearing
        animator?.cancel()
        if (from == null || Geo.distance(from, p) > 500) {
            shownPos = p; shownBearing = bearing
            updateMarkerSource(p, bearing)
            if (camFollow) moveCamera(p, bearing, animate = false)
            return
        }
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            interpolator = LinearInterpolator()
            addUpdateListener { a ->
                if (released) { a.cancel(); return@addUpdateListener }
                val t = (a.animatedValue as Float).toDouble()
                val pos = Geo.interpolate(from, p, t)
                val b = Geo.interpolateBearing(fromBearing, bearing, t)
                shownPos = pos; shownBearing = b
                updateMarkerSource(pos, b)
                // La caméra suit image par image : le véhicule reste fixe à l'écran, c'est la carte qui défile
                if (camFollow) moveCamera(pos, b, animate = false)
            }
            start()
        }
    }

    private fun updateMarkerSource(p: LatLon, bearing: Double) {
        val f = Feature.fromGeometry(Point.fromLngLat(p.lon, p.lat))
        f.addNumberProperty("bearing", bearing)
        (style?.getSource(S_POS) as? GeoJsonSource)?.setGeoJson(f)
    }

    /** Distance (px) entre le bas de l'écran et l'endroit où placer la voiture en navigation (0 = 3/5 de l'écran). */
    @Volatile var navBottomPx: Int = 0

    private fun moveCamera(p: LatLon, bearing: Double, animate: Boolean, durationMs: Int = 900) {
        if (released) return
        val builder = CameraPosition.Builder().target(LatLng(p.lat, p.lon))
        if (navigating) {
            val target = when {
                pedestrian -> 17.8
                !autoZoom -> 16.8
                // 17,4 en ville, 16,3 à 90 km/h, 15,4 sur autoroute
                else -> (17.6 - 0.017 * speedKmh.coerceIn(0, 130)).coerceIn(15.3, 17.4)
            }
            smoothZoom += (target - smoothZoom) * 0.03 // très progressif : pas de « pompage » de l'échelle
            builder.bearing(if (northUp) 0.0 else bearing).tilt(if (pitch3d) 58.0 else 0.0)
                .zoom(smoothZoom)
                // Voiture juste au-dessus du bandeau du bas (navBottomPx), sinon aux 3/5 de l'écran
                .let { b ->
                    val h = viewHeight().toDouble()
                    val low = navBottomPx.toDouble().takeIf { it > 0 && h > 0 && h - 2 * it >= h * 0.2 }
                    if (low != null) b.padding(0.0, h - 2 * low, 0.0, 0.0) else b.padding(0.0, h * 0.35, 0.0, h * 0.15)
                }
        } else {
            builder.zoom(map.cameraPosition.zoom.coerceAtLeast(14.5))
                .bearing(if (headingUp) bearing else 0.0)
                .tilt(if (headingUp && pitch3d) 50.0 else if (headingUp) 0.0 else map.cameraPosition.tilt)
        }
        val update = CameraUpdateFactory.newCameraPosition(builder.build())
        if (animate) map.easeCamera(update, durationMs, false) else map.moveCamera(update)
    }

    fun recenter() {
        follow = true
        navFollow = true
        shownPos?.let { moveCamera(it, shownBearing, animate = true, durationMs = 700) }
    }

    fun overview(points: List<LatLon>, bottomPadding: Int, others: List<List<LatLon>> = emptyList()) {
        if (released) return
        if (points.size < 2) return
        follow = false
        onFollowLost?.invoke()
        val b = LatLngBounds.Builder()
        points.forEach { b.include(LatLng(it.lat, it.lon)) }
        // Tous les itinéraires proposés restent visibles pour les comparer
        others.forEach { l -> l.forEachIndexed { i, p -> if (i % 8 == 0) b.include(LatLng(p.lat, p.lon)) } }
        // Le panneau peut occuper presque tout l'écran : on garde toujours au moins un quart de la hauteur pour la carte
        val h = viewHeight().takeIf { it > 0 } ?: 2000
        val bottom = bottomPadding.coerceIn(0, (h * 0.75).toInt() - 220)
        runCatching { map.animateCamera(CameraUpdateFactory.newLatLngBounds(b.build(), 100, 220, 100, bottom), 900) }
    }

    fun flyTo(p: LatLon, zoom: Double = 16.0) {
        if (released) return
        follow = false
        onFollowLost?.invoke()
        map.animateCamera(CameraUpdateFactory.newCameraPosition(
            CameraPosition.Builder().target(LatLng(p.lat, p.lon)).zoom(zoom).tilt(if (pitch3d) 45.0 else 0.0).bearing(0.0).build()), 1200)
    }

    fun startNavigationCamera() {
        if (released) return
        navigating = true
        follow = true
        navFollow = true
        shownPos?.let { moveCamera(it, shownBearing, animate = true, durationMs = 1200) }
    }

    fun stopNavigationCamera() {
        if (released) return
        navigating = false
        follow = true
        shownPos?.let { p ->
            map.animateCamera(CameraUpdateFactory.newCameraPosition(
                CameraPosition.Builder().target(LatLng(p.lat, p.lon)).zoom(15.0).tilt(0.0).bearing(0.0).padding(0.0, 0.0, 0.0, 0.0).build()), 900)
        }
    }

    fun showRoute(points: List<LatLon>?) = setLine(S_ROUTE, points)
    /** Trajet réellement parcouru (null = rien). */
    fun showTrack(points: List<LatLon>?) = setLine(S_TRACK, points)
    fun showAlternative(points: List<LatLon>?) = setLine(S_ALT, points)

    /** Un itinéraire à dessiner : ses points, son numéro d'option (-1 : pas sélectionnable). */
    data class AltLine(val points: List<LatLon>, val index: Int = -1)
    /** Étiquette posée sur un itinéraire : durée, et si c'est l'itinéraire choisi. */
    data class RouteLabel(val at: LatLon, val text: String, val selected: Boolean, val index: Int = -1)

    /** Itinéraires non choisis (gris-bleu), tous à la fois ; un toucher dessus le choisit. */
    fun showAlternatives(lines: List<AltLine>, labels: List<RouteLabel> = emptyList()) {
        if (released) return
        val src = style?.getSource(S_ALT) as? GeoJsonSource ?: return
        src.setGeoJson(FeatureCollection.fromFeatures(lines.filter { it.points.size >= 2 }.map { l ->
            Feature.fromGeometry(LineString.fromLngLats(l.points.map { Point.fromLngLat(it.lon, it.lat) })).apply {
                if (l.index >= 0) addNumberProperty("idx", l.index)
            }
        }))
        (style?.getSource(S_LABELS) as? GeoJsonSource)?.setGeoJson(FeatureCollection.fromFeatures(labels.map { lb ->
            Feature.fromGeometry(Point.fromLngLat(lb.at.lon, lb.at.lat)).apply {
                addStringProperty("label", lb.text)
                addNumberProperty("sel", if (lb.selected) 1 else 0)
                if (lb.index >= 0) addNumberProperty("idx", lb.index)
            }
        }))
    }

    private fun setLine(source: String, points: List<LatLon>?) {
        val src = style?.getSource(source) as? GeoJsonSource ?: return
        if (points == null || points.size < 2) {
            src.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
        } else {
            src.setGeoJson(LineString.fromLngLats(points.map { Point.fromLngLat(it.lon, it.lat) }))
        }
    }

    fun showDestination(p: LatLon?) {
        val src = style?.getSource(S_DEST) as? GeoJsonSource ?: return
        if (p == null) src.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
        else src.setGeoJson(Feature.fromGeometry(Point.fromLngLat(p.lon, p.lat)))
    }

    fun showStops(stops: List<LatLon>) {
        val src = style?.getSource(S_STOPS) as? GeoJsonSource ?: return
        src.setGeoJson(FeatureCollection.fromFeatures(stops.mapIndexed { i, p ->
            Feature.fromGeometry(Point.fromLngLat(p.lon, p.lat)).apply { addStringProperty("n", "${i + 1}") }
        }))
    }

    /** Feux tricolores sur l'itinéraire affiché (vide = aucun). */
    fun showSignals(points: List<LatLon>) {
        val src = style?.getSource(S_SIGNALS) as? GeoJsonSource ?: return
        src.setGeoJson(FeatureCollection.fromFeatures(points.map { p -> Feature.fromGeometry(Point.fromLngLat(p.lon, p.lat)) }))
    }

    /** Travaux à afficher (vide = aucun). */
    fun showRoadworks(points: List<LatLon>) {
        val src = style?.getSource(S_WORKS) as? GeoJsonSource ?: return
        src.setGeoJson(FeatureCollection.fromFeatures(points.map { p -> Feature.fromGeometry(Point.fromLngLat(p.lon, p.lat)) }))
    }

    /** Petit feu tricolore (boîtier sombre, rouge / orange / vert) dessiné à la densité de l'écran. */
    private fun signalBitmap(): android.graphics.Bitmap {
        val dp = context.resources.displayMetrics.density
        val w = (16 * dp).toInt(); val h = (34 * dp).toInt()
        val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val cv = android.graphics.Canvas(bmp)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        val box = android.graphics.RectF(1.5f * dp, 1.5f * dp, w - 1.5f * dp, h - 1.5f * dp)
        paint.color = android.graphics.Color.WHITE
        cv.drawRoundRect(android.graphics.RectF(0f, 0f, w.toFloat(), h.toFloat()), 5 * dp, 5 * dp, paint)
        paint.color = android.graphics.Color.parseColor("#263238")
        cv.drawRoundRect(box, 4 * dp, 4 * dp, paint)
        val r = 3.6f * dp
        listOf("#F44336", "#FFB300", "#43A047").forEachIndexed { i, c ->
            paint.color = android.graphics.Color.parseColor(c)
            cv.drawCircle(w / 2f, box.top + (box.height() / 6f) * (2 * i + 1), r, paint)
        }
        return bmp
    }

    fun showResults(places: List<Place>) {
        val src = style?.getSource(S_RESULTS) as? GeoJsonSource ?: return
        src.setGeoJson(FeatureCollection.fromFeatures(places.map { pl ->
            Feature.fromGeometry(Point.fromLngLat(pl.location.lon, pl.location.lat)).apply { addStringProperty("title", pl.name) }
        }))
    }

    fun release() {
        released = true
        animator?.cancel(); animator = null
        pulse?.cancel(); pulse = null
        style = null
        onUserMovedMap = null; onMapLongPress = null; onFeatureTap = null
    }

    @Suppress("unused")
    private fun PointF.toLatLon(): LatLon = map.projection.fromScreenLocation(this).let { LatLon(it.latitude, it.longitude) }

    companion object {
        private const val S_ROUTE = "nav-route"
        private const val S_ALT = "nav-route-alt"
        private const val S_POS = "nav-position"
        private const val S_DEST = "nav-destination"
        private const val S_RESULTS = "nav-results"
        private const val S_STOPS = "navgps-stops"
        private const val S_SIGNALS = "navgps-signals"
        private const val L_SIGNALS = "navgps-signals"
        private const val IMG_SIGNAL = "navgps-feu"
        private const val S_WORKS = "navgps-travaux"
        private const val S_TRACK = "navgps-trace"
        private const val L_TRACK = "navgps-trace"
        private const val L_TRACK_CASE = "navgps-trace-case"
        private const val L_WORKS = "navgps-travaux"
        private const val IMG_WORKS = "navgps-travaux"
        private const val L_STOPS = "navgps-stops"
        private const val L_STOPS_LABEL = "navgps-stops-label"
        private const val L_ALT = "nav-route-alt"
        private const val L_ALT_CASE = "nav-route-alt-case"
        private const val S_TRAFFIC = "navgps-traffic"
        private const val L_TRAFFIC = "navgps-traffic"
        private const val L_TRAFFIC_JAM = "navgps-traffic-jam"
        private const val L_ALT_LABEL = "nav-route-labels"
        private const val S_LABELS = "nav-route-labels"
        private const val L_ROUTE_GLOW = "nav-route-glow"
        private const val L_ROUTE_CASE = "nav-route-case"
        private const val L_ROUTE = "nav-route-line"
        private const val L_ROUTE_CORE = "nav-route-core"
        private const val L_RESULTS = "nav-results"
        private const val L_RESULTS_LABEL = "nav-results-label"
        private const val L_DEST_HALO = "nav-dest-halo"
        private const val L_DEST = "nav-dest"
        private const val L_POS_HALO = "nav-pos-halo"
        private const val L_POS_DOT = "nav-pos-dot"
        private const val L_POS_CAR = "nav-pos-car"
    }
}

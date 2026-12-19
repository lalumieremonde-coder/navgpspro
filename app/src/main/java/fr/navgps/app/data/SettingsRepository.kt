package fr.navgps.app.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import fr.navgps.app.BuildConfig
import fr.navgps.app.map.CarIcon
import fr.navgps.app.routing.TravelMode
import fr.navgps.app.voice.VoiceCatalog
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "settings")

data class AppSettings(
    val carIcon: CarIcon = CarIcon.CYAN_SEDAN,
    val voiceId: String = VoiceCatalog.ANDROID_TTS,
    val voiceEnabled: Boolean = true,
    val speechRate: Float = 1.0f,
    val defaultMode: TravelMode = TravelMode.CAR,
    val map3d: Boolean = true,
    val buildings3d: Boolean = true,
    val mapDark: Boolean = false,
    val catalogUrl: String = BuildConfig.DEFAULT_CATALOG_URL,
    val onboardingDone: Boolean = false,
    // --- Navigation ---
    /** Itinéraires par les grands axes (évite de couper par les petites routes). */
    val mainRoads: Boolean = false,
    /** Alerte de vitesse : tolérance en km/h ; -1 = désactivée. */
    val speedTolerance: Int = 5,
    val cameraAlerts: Boolean = true,
    /** Zones de danger au lieu de l'emplacement exact des radars (obligatoire en France). */
    val dangerZones: Boolean = true,
    val laneVoice: Boolean = true,
    val longStretchVoice: Boolean = true,
    /** Zoom automatique selon la vitesse. */
    val autoZoom: Boolean = true,
    /** Nord en haut pendant la navigation (sinon : sens de la marche). */
    val northUp: Boolean = false,
    // --- Carte ---
    /** Carte sombre automatique entre le coucher et le lever du soleil. */
    val autoDark: Boolean = false,
    // --- Simulation ---
    val simFactor: Float = 1f,
    // --- Ma voiture (consommation et coût des trajets) ---
    val vehicle: fr.navgps.app.routing.Vehicle? = null,
    /** Tarif moyen des péages (€/km, voiture) pour estimer leur prix. */
    val tollRatePerKm: Float = 0.11f,
    // --- Vélo ---
    val bike: fr.navgps.app.routing.BikeOptions = fr.navgps.app.routing.BikeOptions(),
    /** Cycliste et vélo pour l'analyse des sorties (puissance, calories). */
    val bikeSetup: fr.navgps.app.ride.BikeSetup = fr.navgps.app.ride.BikeSetup(),
    /** Enregistrer automatiquement les trajets guidés à vélo. */
    val autoRecordBike: Boolean = true,
    // --- Trafic en temps réel (TomTom, clé personnelle) ---
    val tomtomKey: String = "",
    /** Couleurs du trafic sur la carte (bouton rond « Trafic »). */
    val trafficOn: Boolean = false,
    // --- Volume et sons (1.8) ---
    /** Volume de la voix : 1 = normal (niveau normalisé), jusqu'à 2 = renforcé. Plus fort par défaut. */
    val voiceVolume: Float = 1.4f,
    /** Sons d'alerte : « tone:N » (sons intégrés), « uri:… » (son du téléphone ou fichier), « none ». */
    val soundDanger: String = "tone:0",
    val soundSpeed: String = "tone:5",
    val soundGps: String = "tone:12",
    /** Alerte quand le signal GPS est perdu pendant le guidage. */
    val gpsLostAlert: Boolean = true,
    // --- Météo et travaux (1.9) ---
    /** Prévisions météo sur le trajet (Open-Meteo). Désactivé = aucune connexion pour la météo. */
    val weatherOn: Boolean = false,
    /** En navigation, annoncer l'entrée dans une zone de météo défavorable (si [weatherOn]). */
    val weatherAlerts: Boolean = true,
    /** Travaux signalés par TomTom (carte + annonce), seulement si le trafic est activé. */
    val roadworksOn: Boolean = true,
    val soundWeather: String = "tone:8",
)

class SettingsRepository(private val context: Context) {
    private object K {
        val car = stringPreferencesKey("car_icon")
        val voice = stringPreferencesKey("voice_id")
        val voiceOn = booleanPreferencesKey("voice_enabled")
        val rate = floatPreferencesKey("speech_rate")
        val mode = stringPreferencesKey("default_mode")
        val map3d = booleanPreferencesKey("map_3d")
        val buildings = booleanPreferencesKey("buildings_3d")
        val mapDark = booleanPreferencesKey("map_dark")
        val catalog = stringPreferencesKey("catalog_url")
        val onboarding = booleanPreferencesKey("onboarding_done")
        val mainRoads = booleanPreferencesKey("main_roads")
        val speedTol = androidx.datastore.preferences.core.intPreferencesKey("speed_tolerance")
        val cameras = booleanPreferencesKey("camera_alerts")
        val zones = booleanPreferencesKey("danger_zones")
        val laneVoice = booleanPreferencesKey("lane_voice")
        val longVoice = booleanPreferencesKey("long_stretch_voice")
        val autoZoom = booleanPreferencesKey("auto_zoom")
        val northUp = booleanPreferencesKey("north_up")
        val autoDark = booleanPreferencesKey("auto_dark")
        val simFactor = floatPreferencesKey("sim_factor")
        val vehicle = stringPreferencesKey("vehicle")
        val tollRate = floatPreferencesKey("toll_rate")
        val bikeSpeed = androidx.datastore.preferences.core.intPreferencesKey("bike_speed")
        val bikeType = stringPreferencesKey("bike_type")
        val bikeHills = booleanPreferencesKey("bike_avoid_hills")
        val bikeSetup = stringPreferencesKey("bike_setup")
        val autoRecord = booleanPreferencesKey("auto_record_bike")
        val tomtomKey = stringPreferencesKey("tomtom_key")
        val trafficOn = booleanPreferencesKey("traffic_on")
        val voiceVolume = floatPreferencesKey("voice_volume")
        val soundDanger = stringPreferencesKey("sound_danger")
        val soundSpeed = stringPreferencesKey("sound_speed")
        val soundGps = stringPreferencesKey("sound_gps")
        val gpsLost = booleanPreferencesKey("gps_lost_alert")
        val weatherOn = booleanPreferencesKey("weather_on")
        val weatherAlerts = booleanPreferencesKey("weather_alerts")
        val roadworksOn = booleanPreferencesKey("roadworks_on")
        val soundWeather = stringPreferencesKey("sound_weather")
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { p -> p.toSettings() }

    private fun Preferences.toSettings() = AppSettings(
        carIcon = this[K.car]?.let { runCatching { CarIcon.valueOf(it) }.getOrNull() } ?: CarIcon.CYAN_SEDAN,
        voiceId = this[K.voice] ?: VoiceCatalog.ANDROID_TTS,
        voiceEnabled = this[K.voiceOn] ?: true,
        speechRate = this[K.rate] ?: 1.0f,
        defaultMode = this[K.mode]?.let { runCatching { TravelMode.valueOf(it) }.getOrNull() } ?: TravelMode.CAR,
        map3d = this[K.map3d] ?: true,
        buildings3d = this[K.buildings] ?: true,
        mapDark = this[K.mapDark] ?: false,
        // Une adresse invalide enregistrée par une ancienne version (ex. « Occitanie ») est ignorée.
        catalogUrl = (this[K.catalog] ?: BuildConfig.DEFAULT_CATALOG_URL).takeIf { CatalogUrl.isValidOrEmpty(it) } ?: "",
        onboardingDone = this[K.onboarding] ?: false,
        mainRoads = this[K.mainRoads] ?: false,
        speedTolerance = this[K.speedTol] ?: 5,
        cameraAlerts = this[K.cameras] ?: true,
        dangerZones = this[K.zones] ?: true,
        laneVoice = this[K.laneVoice] ?: true,
        longStretchVoice = this[K.longVoice] ?: true,
        autoZoom = this[K.autoZoom] ?: true,
        northUp = this[K.northUp] ?: false,
        autoDark = this[K.autoDark] ?: false,
        simFactor = this[K.simFactor] ?: 1f,
        vehicle = fr.navgps.app.routing.Vehicle.decode(this[K.vehicle]),
        tollRatePerKm = this[K.tollRate] ?: 0.11f,
        bike = fr.navgps.app.routing.BikeOptions(
            speedKmh = this[K.bikeSpeed] ?: 16,
            type = this[K.bikeType]?.let { runCatching { fr.navgps.app.routing.BikeType.valueOf(it) }.getOrNull() } ?: fr.navgps.app.routing.BikeType.HYBRID,
            avoidHills = this[K.bikeHills] ?: false,
        ),
        bikeSetup = fr.navgps.app.ride.BikeSetup.decode(this[K.bikeSetup]),
        autoRecordBike = this[K.autoRecord] ?: true,
        tomtomKey = fr.navgps.app.routing.TrafficCheck.cleanKey(this[K.tomtomKey] ?: ""),
        trafficOn = this[K.trafficOn] ?: false,
        voiceVolume = this[K.voiceVolume] ?: 1.4f,
        soundDanger = this[K.soundDanger] ?: "tone:0",
        soundSpeed = this[K.soundSpeed] ?: "tone:5",
        soundGps = this[K.soundGps] ?: "tone:12",
        gpsLostAlert = this[K.gpsLost] ?: true,
        weatherOn = this[K.weatherOn] ?: false,
        weatherAlerts = this[K.weatherAlerts] ?: true,
        roadworksOn = this[K.roadworksOn] ?: true,
        soundWeather = this[K.soundWeather] ?: "tone:8",
    )

    suspend fun setCarIcon(v: CarIcon) = context.dataStore.edit { it[K.car] = v.name }
    suspend fun setVoice(id: String) = context.dataStore.edit { it[K.voice] = id }
    suspend fun setVoiceEnabled(v: Boolean) = context.dataStore.edit { it[K.voiceOn] = v }
    suspend fun setSpeechRate(v: Float) = context.dataStore.edit { it[K.rate] = v }
    suspend fun setDefaultMode(v: TravelMode) = context.dataStore.edit { it[K.mode] = v.name }
    suspend fun setMap3d(v: Boolean) = context.dataStore.edit { it[K.map3d] = v }
    suspend fun setMapDark(v: Boolean) = context.dataStore.edit { it[K.mapDark] = v }
    suspend fun setBuildings3d(v: Boolean) = context.dataStore.edit { it[K.buildings] = v }
    suspend fun setCatalogUrl(v: String) = context.dataStore.edit { it[K.catalog] = v.trim() }
    suspend fun setMainRoads(v: Boolean) = context.dataStore.edit { it[K.mainRoads] = v }
    suspend fun setSpeedTolerance(v: Int) = context.dataStore.edit { it[K.speedTol] = v }
    suspend fun setDangerZones(v: Boolean) = context.dataStore.edit { it[K.zones] = v }
    suspend fun setCameraAlerts(v: Boolean) = context.dataStore.edit { it[K.cameras] = v }
    suspend fun setLaneVoice(v: Boolean) = context.dataStore.edit { it[K.laneVoice] = v }
    suspend fun setLongStretchVoice(v: Boolean) = context.dataStore.edit { it[K.longVoice] = v }
    suspend fun setAutoZoom(v: Boolean) = context.dataStore.edit { it[K.autoZoom] = v }
    suspend fun setNorthUp(v: Boolean) = context.dataStore.edit { it[K.northUp] = v }
    suspend fun setAutoDark(v: Boolean) = context.dataStore.edit { it[K.autoDark] = v }
    suspend fun setSimFactor(v: Float) = context.dataStore.edit { it[K.simFactor] = v }
    suspend fun setVehicle(v: fr.navgps.app.routing.Vehicle?) = context.dataStore.edit {
        if (v == null) it.remove(K.vehicle) else it[K.vehicle] = v.encode()
    }
    suspend fun setTollRate(v: Float) = context.dataStore.edit { it[K.tollRate] = v.coerceIn(0f, 1f) }
    suspend fun setBike(v: fr.navgps.app.routing.BikeOptions) = context.dataStore.edit {
        it[K.bikeSpeed] = v.speedKmh.coerceIn(5, 45); it[K.bikeType] = v.type.name; it[K.bikeHills] = v.avoidHills
    }
    suspend fun setBikeSetup(v: fr.navgps.app.ride.BikeSetup) = context.dataStore.edit { it[K.bikeSetup] = v.encode() }
    suspend fun setAutoRecordBike(v: Boolean) = context.dataStore.edit { it[K.autoRecord] = v }
    suspend fun setTomtomKey(v: String) = context.dataStore.edit { it[K.tomtomKey] = fr.navgps.app.routing.TrafficCheck.cleanKey(v) }
    suspend fun setTrafficOn(v: Boolean) = context.dataStore.edit { it[K.trafficOn] = v }
    suspend fun setVoiceVolume(v: Float) = context.dataStore.edit { it[K.voiceVolume] = v }
    suspend fun setSoundDanger(v: String) = context.dataStore.edit { it[K.soundDanger] = v }
    suspend fun setSoundSpeed(v: String) = context.dataStore.edit { it[K.soundSpeed] = v }
    suspend fun setSoundGps(v: String) = context.dataStore.edit { it[K.soundGps] = v }
    suspend fun setGpsLostAlert(v: Boolean) = context.dataStore.edit { it[K.gpsLost] = v }
    suspend fun setWeatherOn(v: Boolean) = context.dataStore.edit { it[K.weatherOn] = v }
    suspend fun setWeatherAlerts(v: Boolean) = context.dataStore.edit { it[K.weatherAlerts] = v }
    suspend fun setRoadworksOn(v: Boolean) = context.dataStore.edit { it[K.roadworksOn] = v }
    suspend fun setSoundWeather(v: String) = context.dataStore.edit { it[K.soundWeather] = v }
    suspend fun setOnboardingDone() = context.dataStore.edit { it[K.onboarding] = true }
}

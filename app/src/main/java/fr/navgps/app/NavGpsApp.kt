package fr.navgps.app

import android.app.Application
import fr.navgps.app.data.RegionRepository
import fr.navgps.app.data.SettingsRepository
import fr.navgps.app.navigation.LocationProvider
import fr.navgps.app.routing.OfflineRouter
import fr.navgps.app.search.SearchRepository
import fr.navgps.app.voice.VoiceGuide
import fr.navgps.app.voice.VoiceStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import org.maplibre.android.MapLibre
import java.util.concurrent.TimeUnit

/** Conteneur d'objets partagés (injection de dépendances manuelle). */
class NavGpsApp : Application(), androidx.lifecycle.ViewModelStoreOwner {
    // Guidage partagé par l'écran du téléphone et celui de la voiture (Android Auto) : un seul modèle pour toute l'application
    override val viewModelStore = androidx.lifecycle.ViewModelStore()
    private val mapVmLazy = lazy {
        androidx.lifecycle.ViewModelProvider(this, androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.getInstance(this))[fr.navgps.app.ui.map.MapViewModel::class.java]
    }
    val mapViewModel: fr.navgps.app.ui.map.MapViewModel by mapVmLazy
    /** Écrans ouverts : téléphone (activité) et voiture (Android Auto). Sans écran ni guidage, le GPS est coupé. */
    @Volatile var phoneUi = false
    @Volatile var carUi = false
    /** Android manque de mémoire : hors guidage, on libère la voix et les copies en mémoire (sinon Android ferme l'application). */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        @Suppress("DEPRECATION")
        if (level < android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND && level != android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) return
        val navigating = mapVmLazy.isInitialized() && runCatching { mapViewModel.state.value.screen == fr.navgps.app.ui.map.Screen.NAVIGATION }.getOrDefault(true)
        if (navigating || carUi) return
        runCatching { voice.trimMemory() }
        runCatching { router.trimCaches() }
    }

    fun releaseGpsIfIdle() { if (!phoneUi && !carUi) mapViewModel.stopLocationIfIdle() }

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val http by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }
    val settings by lazy { SettingsRepository(this) }
    val regions by lazy { RegionRepository(this, http) }
    val router by lazy { OfflineRouter { dir -> fr.navgps.app.routing.ValhallaAndroid(dir) } }
    /** Reprise des cartes de NavGPS (GraphHopper) déjà présentes sur le téléphone. */
    val navgpsImport by lazy { fr.navgps.app.data.NavGpsImport(this) }
    /** Réseau routier Valhalla (tuiles publiées sur GitHub). */
    /** Régions toutes prêtes (préparées sur GitHub). */
    val regionPacks by lazy { fr.navgps.app.data.RegionPacks(http) { fr.navgps.app.data.RoutingTiles.DEFAULT_BASE } }
    val routingTiles by lazy { fr.navgps.app.data.RoutingTiles(this, http) { fr.navgps.app.data.RoutingTiles.DEFAULT_BASE } }
    val onlineSearch by lazy { fr.navgps.app.search.OnlineSearch(http) }
    val regionBuilder by lazy { fr.navgps.app.regionbuild.RegionBuilder(this, http, regions) }
    val regionBuilds by lazy { fr.navgps.app.regionbuild.RegionBuildManager(this) }
    val mapUpdates by lazy { fr.navgps.app.data.MapUpdates(this) }
    val search by lazy { SearchRepository() }
    val voiceStore by lazy { VoiceStore(this, http) }
    val voice by lazy { VoiceGuide(this, voiceStore) }
    val location by lazy { LocationProvider(this) }
    val places by lazy { fr.navgps.app.data.PlacesStore(this) }
    val tripLog by lazy { fr.navgps.app.data.TripLog(this) }
    /** Demande venant de « Mes trajets » pour la carte : ("voir" ou "rejouer", heure de départ, titre). */
    val trackRequest = kotlinx.coroutines.flow.MutableStateFlow<Triple<String, Long, String>?>(null)
    val tripTracks by lazy { fr.navgps.app.data.TripTracks(java.io.File(filesDir, "traces")) }
    val fuelPrices by lazy { fr.navgps.app.data.FuelPrices(this, http) }
    val coverage by lazy { fr.navgps.app.data.RegionCoverage(this, regions) }

    override fun onCreate() {
        super.onCreate()
        CrashReporter.install(this)
        CrashReporter.watchMainThread(this)
        MapLibre.getInstance(this) // hors ligne : aucune clé, aucun serveur de tuiles

        regionBuilder.keepOsm = { mapUpdates.keepOsm }
        regions.onBeforeReplace = { id -> router.close(id); search.close(id) }
        regions.onInstalled = { id -> appScope.launch(Dispatchers.IO) { openRegion(id) } }
        regions.onDeleted = { id -> appScope.launch(Dispatchers.IO) { runCatching { routingTiles.removeRegion(id) } } }

        // Réseau routier Valhalla : un moteur par jeu de tuiles ; la carte installée qui couvre un point donne le jeu
        router.locator = { p -> coverage.installedAt(p)?.info?.id }
        router.datasetOfRegion = { id -> routingTiles.datasetOf(id) }
        routingTiles.onChanged = { openRouting() }
        appScope.launch(Dispatchers.IO) {
            openRouting()
            regions.installed.value.forEach { openRegion(it.info.id) }
        }
        // Appliquer les réglages de voix
        appScope.launch {
            settings.settings.map { Triple(it.voiceId, it.voiceEnabled, it.speechRate) }.distinctUntilChanged()
                .collect { (id, on, rate) ->
                    voice.enabled = on
                    voice.speed = rate
                    voice.selectVoice(id)
                }
        }
        appScope.launch {
            settings.settings.map { it.voiceVolume }.distinctUntilChanged().collect { voice.volume = it }
        }
    }

    /** (Ré)ouvre les moteurs Valhalla sur les dossiers de tuiles installés. */
    @Synchronized
    fun openRouting() {
        val dirs = routingTiles.tileDirs()
        (router.loadedDatasets - dirs.keys).forEach { router.closeDataset(it) }
        dirs.forEach { (id, dir) -> runCatching { router.closeDataset(id); router.openDataset(id, dir) } }
        router.crossings = routingTiles.crossings()
    }

    private fun openRegion(id: String) {
        val r = regions.installed.value.firstOrNull { it.info.id == id } ?: return
        router.openJunctions(id, r.junctionsDb)
        search.open(id, r.searchDb)
    }
}

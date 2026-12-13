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
class NavGpsApp : Application() {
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
    val router by lazy { OfflineRouter() }
    val onlineSearch by lazy { fr.navgps.app.search.OnlineSearch(http) }
    val regionBuilder by lazy { fr.navgps.app.regionbuild.RegionBuilder(this, http, regions) }
    val regionBuilds by lazy { fr.navgps.app.regionbuild.RegionBuildManager(this) }
    val mapUpdates by lazy { fr.navgps.app.data.MapUpdates(this) }
    val search by lazy { SearchRepository() }
    val voiceStore by lazy { VoiceStore(this, http) }
    val voice by lazy { VoiceGuide(this, voiceStore) }
    val location by lazy { LocationProvider(this) }
    val places by lazy { fr.navgps.app.data.PlacesStore(this) }
    val fuelPrices by lazy { fr.navgps.app.data.FuelPrices(this, http) }
    val coverage by lazy { fr.navgps.app.data.RegionCoverage(this, regions) }

    override fun onCreate() {
        super.onCreate()
        CrashReporter.install(this)
        MapLibre.getInstance(this) // hors ligne : aucune clé, aucun serveur de tuiles

        regionBuilder.keepOsm = { mapUpdates.keepOsm }
        regions.onBeforeReplace = { id -> router.close(id); search.close(id) }
        regions.onInstalled = { id -> appScope.launch(Dispatchers.IO) { openRegion(id) } }

        // Trajets entre cartes : la carte installée qui couvre un point
        router.locator = { p -> coverage.installedAt(p)?.info?.id }
        router.gatewayCacheFile = java.io.File(filesDir, "passages-cartes.txt")
        router.outlineOf = { id -> coverage.outline(id) }
        appScope.launch(Dispatchers.IO) {
            regions.installed.value.forEach { openRegion(it.info.id) }
            // Points de passage entre cartes voisines, calculés d'avance (quelques secondes)
            runCatching { router.prepareSeveralMaps() }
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
    }

    private fun openRegion(id: String) {
        val r = regions.installed.value.firstOrNull { it.info.id == id } ?: return
        router.open(id, r.graphDir)
        router.openJunctions(id, r.junctionsDb)
        search.open(id, r.searchDb)
    }
}

package fr.navgps.app.data

import fr.navgps.app.core.LatLon
import fr.navgps.app.routing.Route
import fr.navgps.app.routing.RouteInfo
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * Itinéraires d'un trajet favori, mémorisés pour le rappeler sans rien recalculer :
 * itinéraire de chaque mode, variantes proposées et leurs infos (types de routes, péages, stations, aires…).
 */
@Serializable
data class CachedTrip(
    val format: Int = FORMAT,
    /** Départ réel du calcul (pour « Ma position » : valable seulement si l'on repart du même endroit). */
    val start: LatLon,
    val routes: Map<String, Route> = emptyMap(),
    val routeInfos: Map<String, RouteInfo> = emptyMap(),
    val carOptions: List<Route> = emptyList(),
    val optionInfos: List<RouteInfo?> = emptyList(),
    /** Réseau routier utilisé (versions des jeux de tuiles) : un nouveau réseau impose un nouveau calcul. */
    val network: String = "",
    val savedAt: Long = System.currentTimeMillis(),
) {
    companion object { const val FORMAT = 1 }
}

object TripCache {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false; allowSpecialFloatingPointValues = true }

    // "-2" : depuis 1.5.1 (angles des ronds-points, nombre de voies) ; les anciens fichiers sont recalculés.
    private fun file(dir: File, id: String) = File(File(dir, "trajets"), "$id-2.json.gz")

    fun save(dir: File, id: String, trip: CachedTrip) {
        runCatching {
            val f = file(dir, id).apply { parentFile?.mkdirs() }
            val tmp = File(f.path + ".tmp")
            GZIPOutputStream(tmp.outputStream().buffered()).bufferedWriter().use { it.write(json.encodeToString(CachedTrip.serializer(), trip)) }
            f.delete(); tmp.renameTo(f)
            File(f.parentFile, "$id.json.gz").delete()
        }
    }

    fun load(dir: File, id: String): CachedTrip? = runCatching {
        val f = file(dir, id)
        if (!f.exists()) return null
        GZIPInputStream(f.inputStream().buffered()).bufferedReader().use { json.decodeFromString(CachedTrip.serializer(), it.readText()) }
    }.getOrNull()?.takeIf { it.format == CachedTrip.FORMAT }

    fun delete(dir: File, id: String) { file(dir, id).delete(); File(File(dir, "trajets"), "$id.json.gz").delete() }
}

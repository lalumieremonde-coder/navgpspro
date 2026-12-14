package fr.navgps.app.navigation

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import fr.navgps.app.core.LatLon
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/**
 * Positions GPS via le LocationManager d'Android (sans services Google : 100 % libre et hors ligne).
 */
class LocationProvider(context: Context) {
    private val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager

    @SuppressLint("MissingPermission")
    fun lastKnown(): Fix? {
        val l = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
            .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
        return l?.toFix()
    }

    @SuppressLint("MissingPermission")
    fun updates(intervalMs: Long = 1000): Flow<Fix> = callbackFlow {
        var lastGpsAt = 0L
        // Objet complet, pas de lambda : avant Android 11, onProviderEnabled/onProviderDisabled/onStatusChanged
        // n'ont pas d'implémentation par défaut, et un GPS coupé faisait planter l'application (AbstractMethodError).
        val listener = object : LocationListener {
            override fun onLocationChanged(loc: Location) {
                if (loc.provider == LocationManager.GPS_PROVIDER) lastGpsAt = System.currentTimeMillis()
                // N'utiliser le réseau que si le GPS est muet depuis 5 s
                if (loc.provider != LocationManager.GPS_PROVIDER && System.currentTimeMillis() - lastGpsAt < 5000) return
                trySend(loc.toFix())
            }
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
            @Deprecated("Remplacé depuis Android 10, mais obligatoire avant Android 11")
            @Suppress("OVERRIDE_DEPRECATION")
            override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
        }
        runCatching { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, intervalMs, 0f, listener, Looper.getMainLooper()) }
        if (lm.allProviders.contains(LocationManager.NETWORK_PROVIDER)) {
            runCatching { lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 3000, 5f, listener, Looper.getMainLooper()) }
        }
        awaitClose { lm.removeUpdates(listener) }
    }

    fun isGpsEnabled() = runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)

    private fun Location.toFix() = Fix(
        position = LatLon(latitude, longitude),
        bearing = if (hasBearing() && hasSpeed() && speed > 1.2f) bearing else null,
        speedMps = if (hasSpeed()) speed else null,
        accuracyM = if (hasAccuracy()) accuracy else 30f,
        timeMillis = System.currentTimeMillis(),
    )
}

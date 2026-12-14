package fr.navgps.app.ride

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import fr.navgps.app.MainActivity
import fr.navgps.app.core.Geo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter

/** Sortie en cours d'enregistrement : chiffres affichés en direct. */
data class LiveRide(
    val id: String, val startMs: Long, val distanceM: Double = 0.0, val speedKmh: Double = 0.0,
    val maxKmh: Double = 0.0, val points: Int = 0, val barometer: Boolean = false, val lastFixMs: Long = 0L,
)

/**
 * Enregistrement d'une sortie à vélo, même écran éteint (service au premier plan, type « localisation ») :
 * un point GPS par seconde, avec la pression du baromètre si le téléphone en a un (dénivelé précis).
 * Chaque point est écrit aussitôt dans le fichier de la sortie.
 */
class RideRecorderService : Service(), LocationListener, SensorEventListener {
    private var writer: BufferedWriter? = null
    private var ride: Ride? = null
    private var pressure = Double.NaN
    private var last: Location? = null
    private var wake: PowerManager.WakeLock? = null
    private var sinceFlush = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { finish(); return START_NOT_STICKY }
        if (ride != null) return START_STICKY
        val store = RideStore(File(filesDir, "sorties"))
        val now = System.currentTimeMillis()
        val r = Ride(id = "s$now", startMs = now, setup = BikeSetup.decode(intent?.getStringExtra(EXTRA_SETUP)),
            name = intent?.getStringExtra(EXTRA_NAME).orEmpty())
        store.save(r)
        ride = r
        writer = BufferedWriter(FileWriter(store.points(r.id), true))
        startInForeground()
        val lm = getSystemService(LocationManager::class.java)
        @SuppressLint("MissingPermission")
        val ok = runCatching { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this, Looper.getMainLooper()) }.isSuccess
        val sm = getSystemService(SensorManager::class.java)
        val baro = sm?.getDefaultSensor(Sensor.TYPE_PRESSURE)
        if (baro != null) sm.registerListener(this, baro, SensorManager.SENSOR_DELAY_NORMAL)
        wake = (getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "navgps:sortie").apply {
            setReferenceCounted(false); acquire(12 * 3600_000L)
        }
        _live.value = LiveRide(r.id, now, barometer = baro != null)
        if (!ok) finish()
        return START_STICKY
    }

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CHANNEL, "Sorties à vélo", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_RIDES, true)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getService(this, 1, Intent(this, RideRecorderService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val n: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("Sortie à vélo en cours d'enregistrement")
            .setContentText("Touchez pour voir la sortie")
            .setContentIntent(open).setOngoing(true)
            .addAction(0, "Arrêter", stop)
            .build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        else startForeground(NOTIF_ID, n)
    }

    override fun onLocationChanged(l: Location) {
        val w = writer ?: return
        val p = RidePoint(l.time.takeIf { it > 0 } ?: System.currentTimeMillis(), l.latitude, l.longitude,
            if (l.hasAltitude()) l.altitude else Double.NaN, pressure,
            if (l.hasSpeed()) l.speed.toDouble() else Double.NaN, if (l.hasAccuracy()) l.accuracy.toDouble() else Double.NaN)
        runCatching { w.write(RideStore.line(p)); w.newLine(); if (++sinceFlush >= 5) { w.flush(); sinceFlush = 0 } }
        val prev = last
        val cur = _live.value ?: return
        val d = if (prev != null && l.accuracy <= 30) Geo.distance(prev.latitude, prev.longitude, l.latitude, l.longitude) else 0.0
        val kmh = if (l.hasSpeed()) l.speed * 3.6 else 0.0
        if (prev == null || l.accuracy <= 30) last = l
        _live.value = cur.copy(distanceM = cur.distanceM + (if (d < 200) d else 0.0), speedKmh = kmh,
            maxKmh = if (l.accuracy <= 20) maxOf(cur.maxKmh, kmh) else cur.maxKmh, points = cur.points + 1, lastFixMs = System.currentTimeMillis())
    }

    override fun onSensorChanged(e: SensorEvent) { pressure = e.values[0].toDouble() }
    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    @Deprecated("") override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}

    private fun finish() {
        runCatching { getSystemService(LocationManager::class.java).removeUpdates(this) }
        runCatching { getSystemService(SensorManager::class.java)?.unregisterListener(this) }
        runCatching { writer?.flush(); writer?.close() }
        writer = null
        ride?.let { r ->
            val store = RideStore(File(filesDir, "sorties"))
            val live = _live.value
            store.save((store.get(r.id) ?: r).copy(endMs = System.currentTimeMillis(), distanceM = live?.distanceM ?: 0.0))
            _finished.value = r.id
        }
        ride = null
        _live.value = null
        runCatching { wake?.release() }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (ride != null) finish()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "sorties"
        private const val NOTIF_ID = 4242
        private const val ACTION_STOP = "fr.navgps.app.ride.STOP"
        private const val EXTRA_SETUP = "setup"
        private const val EXTRA_NAME = "name"
        private val _live = MutableStateFlow<LiveRide?>(null)
        /** Sortie en cours (null : aucun enregistrement). */
        val live: StateFlow<LiveRide?> = _live.asStateFlow()
        private val _finished = MutableStateFlow<String?>(null)
        /** Dernière sortie terminée (pour l'ouvrir). */
        val finished: StateFlow<String?> = _finished.asStateFlow()

        fun start(context: Context, setup: BikeSetup, name: String = "") {
            ContextCompat.startForegroundService(context, Intent(context, RideRecorderService::class.java)
                .putExtra(EXTRA_SETUP, setup.encode()).putExtra(EXTRA_NAME, name))
        }

        fun stop(context: Context) {
            if (_live.value == null) return
            context.startService(Intent(context, RideRecorderService::class.java).setAction(ACTION_STOP))
        }
    }
}

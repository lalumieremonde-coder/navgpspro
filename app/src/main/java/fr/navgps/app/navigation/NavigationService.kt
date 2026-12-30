package fr.navgps.app.navigation

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import fr.navgps.app.MainActivity
import fr.navgps.app.NavGpsApp

/**
 * Guidage en cours : service au premier plan (type « localisation ») avec une notification.
 * Le GPS et les annonces continuent quand l'écran du téléphone est éteint, l'application en arrière-plan,
 * ou quand le guidage est affiché sur l'écran de la voiture (Android Auto).
 */
class NavigationService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            // « Arrêter » dans la notification
            runCatching { (application as NavGpsApp).mapViewModel.stopNavigation() }
            stopSelf()
            return START_NOT_STICKY
        }
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CHANNEL, "Guidage en cours", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getService(this, 1, Intent(this, NavigationService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val dest = intent?.getStringExtra(EXTRA_DEST).orEmpty()
        val n: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_directions)
            .setContentTitle("NavGPS Pro : guidage en cours")
            .setContentText(if (dest.isNotBlank()) "Vers $dest" else "Touchez pour revenir à la carte")
            .setOngoing(true).setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .setContentIntent(open)
            .addAction(0, "Arrêter", stop)
            .build()
        runCatching {
            if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            else startForeground(NOTIF_ID, n)
        }.onFailure { stopSelf() }
        return START_NOT_STICKY
    }

    companion object {
        private const val CHANNEL = "guidage"
        private const val NOTIF_ID = 4711
        private const val ACTION_STOP = "fr.navgps.app.nav.STOP"
        private const val EXTRA_DEST = "dest"

        fun start(context: Context, destination: String) {
            runCatching {
                ContextCompat.startForegroundService(context, Intent(context, NavigationService::class.java).putExtra(EXTRA_DEST, destination))
            }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, NavigationService::class.java)) }
        }
    }
}

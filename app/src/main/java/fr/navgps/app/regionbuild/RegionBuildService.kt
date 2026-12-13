package fr.navgps.app.regionbuild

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
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import fr.navgps.app.MainActivity
import fr.navgps.app.NavGpsApp
import fr.navgps.app.data.DownloadState
import fr.navgps.app.data.RegionInfo
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentLinkedQueue

/** File d'attente des régions à préparer (une à la fois, en service de premier plan). */
class RegionBuildManager(private val app: NavGpsApp) {
    internal val queue = ConcurrentLinkedQueue<RegionInfo>()
    /** Régions à compléter seulement (voies et panneaux), pas à reconstruire. */
    internal val junctionsOnly = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())
    /** Régions à mettre à jour (données du jour), avec ce qu'il faut refaire. */
    internal val updates = java.util.concurrent.ConcurrentHashMap<String, RegionBuilder.UpdateOptions>()
    @Volatile internal var currentId: String? = null
    @Volatile internal var currentJob: Job? = null

    fun start(r: RegionInfo, onlyJunctions: Boolean = false) {
        if (currentId == r.id || queue.any { it.id == r.id }) return
        if (onlyJunctions) junctionsOnly += r.id else junctionsOnly -= r.id
        updates -= r.id
        queue += r
        app.regions.setState(r.id, DownloadState.Running(0f, "En attente"))
        ContextCompat.startForegroundService(app, Intent(app, RegionBuildService::class.java))
    }

    /** Mise à jour d'une région installée (modifications OpenStreetMap du jour). */
    fun startUpdate(r: RegionInfo, opt: RegionBuilder.UpdateOptions) {
        if (currentId == r.id || queue.any { it.id == r.id }) return
        junctionsOnly -= r.id
        updates[r.id] = opt
        queue += r
        app.regions.setState(r.id, DownloadState.Running(0f, "Mise à jour en attente"))
        ContextCompat.startForegroundService(app, Intent(app, RegionBuildService::class.java))
    }

    fun cancel(id: String) {
        updates -= id
        queue.removeAll { it.id == id }
        if (currentId == id) currentJob?.cancel()
        app.regions.clearState(id)
    }

    fun isBusy(id: String) = currentId == id || queue.any { it.id == id }
}

class RegionBuildService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loop: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private val app get() = application as NavGpsApp

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannel()
        val n = notification("Préparation des cartes", "Démarrage…", 0f)
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(NOTIF_ID, n)
        if (wakeLock == null) {
            wakeLock = (getSystemService(Context.POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "NavGPS:regions").apply { setReferenceCounted(false); acquire(6 * 3600_000L) }
        }
        if (loop?.isActive != true) loop = scope.launch { runQueue() }
        return START_NOT_STICKY
    }

    private suspend fun runQueue() {
        val m = app.regionBuilds
        while (true) {
            val r = m.queue.poll() ?: break
            m.currentId = r.id
            val job = scope.launch {
                var lastPct = -1
                try {
                    val progress = fr.navgps.app.regionbuild.RegionBuilder.Progress { phase, f ->
                        app.regions.setState(r.id, DownloadState.Running(f, phase))
                        val pct = (f * 100).toInt()
                        if (pct != lastPct) { lastPct = pct; notify(r.name, phase, f) }
                    }
                    val upd = m.updates[r.id]
                    if (upd != null) {
                        val res = app.regionBuilder.update(r, upd, progress)
                        m.updates -= r.id
                        app.regions.clearState(r.id)
                        app.mapUpdates.markUpdated(r.id)
                        notifyDone(if (res.upToDate) "${r.name} est déjà à jour" else "${r.name} est à jour",
                            if (res.upToDate) "Aucune modification OpenStreetMap depuis la dernière mise à jour."
                            else "Données du ${frDate(res.date)}" + (res.viaDiffs?.let { " · $it jour${if (it > 1) "s" else ""} de modifications appliqué${if (it > 1) "s" else ""}" } ?: "") +
                                (if (upd.roads) " · réseau routier recalculé" else ""))
                    } else if (r.id in m.junctionsOnly) {
                        app.regionBuilder.buildJunctionsOnly(r, progress)
                        m.junctionsOnly -= r.id
                        app.regions.installed.value.firstOrNull { it.info.id == r.id }?.let { inst ->
                            app.router.openJunctions(r.id, inst.junctionsDb)
                            // Nouvel index des lieux : remplace l'ancien une fois celui-ci fermé
                            val next = java.io.File(inst.dir, "search.db.new")
                            if (next.exists()) {
                                app.search.close(r.id)
                                inst.searchDb.delete()
                                if (!next.renameTo(inst.searchDb)) { next.copyTo(inst.searchDb, overwrite = true); next.delete() }
                                app.search.open(r.id, inst.searchDb)
                            }
                        }
                        app.regions.clearState(r.id)
                        notifyDone("${r.name} est complétée", "Voies, panneaux, aires, péages et lieux (mairies, écoles, commerces…) disponibles.")
                    } else {
                        app.regionBuilder.build(r, progress)
                        app.regions.clearState(r.id)
                        notifyDone("${r.name} est prête", "Carte, itinéraires et recherche disponibles hors ligne.")
                    }
                } catch (e: CancellationException) {
                    app.regions.clearState(r.id)
                    throw e
                } catch (e: Throwable) {
                    val oom = generateSequence(e) { it.cause }.any { it is OutOfMemoryError }
                    val msg = if (oom) "Mémoire du téléphone insuffisante pour cette région. Choisissez plutôt ses parties dans « Anciennes régions »."
                    else e.message ?: e.javaClass.simpleName
                    app.regions.setState(r.id, DownloadState.Failed(msg))
                    notifyDone("${r.name} : échec", msg)
                }
            }
            m.currentJob = job
            job.join()
            m.currentId = null; m.currentJob = null
        }
        stopForeground(STOP_FOREGROUND_DETACH)
        stopSelf()
    }

    override fun onDestroy() {
        wakeLock?.let { if (it.isHeld) it.release() }
        scope.cancel()
        super.onDestroy()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Préparation des cartes", NotificationManager.IMPORTANCE_LOW))
        }
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun notification(title: String, text: String, f: Float): Notification =
        NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title).setContentText(text)
            .setProgress(1000, (f * 1000).toInt(), false)
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(openApp())
            .build()

    private fun notify(name: String, phase: String, f: Float) {
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, notification("$name · ${(f * 100).toInt()} %", phase, f))
    }

    private fun notifyDone(title: String, text: String) {
        getSystemService(NotificationManager::class.java).notify(
            NOTIF_DONE_ID + title.hashCode() % 1000,
            NotificationCompat.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(title).setContentText(text).setAutoCancel(true).setContentIntent(openApp()).build(),
        )
    }

    private fun frDate(iso: String) = iso.split('-').takeIf { it.size == 3 }?.let { "${it[2]}/${it[1]}/${it[0]}" } ?: iso

    companion object {
        private const val CHANNEL = "regions"
        private const val NOTIF_ID = 42
        private const val NOTIF_DONE_ID = 1000
    }
}

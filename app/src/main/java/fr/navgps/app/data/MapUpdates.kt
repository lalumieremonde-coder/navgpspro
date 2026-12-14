package fr.navgps.app.data

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import androidx.core.app.NotificationCompat
import fr.navgps.app.MainActivity
import fr.navgps.app.NavGpsApp
import fr.navgps.app.regionbuild.OsmUpdates
import fr.navgps.app.regionbuild.RegionBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Calendar

/**
 * Fraîcheur des cartes installées et mises à jour :
 *  - vérification (une petite requête par extrait Geofabrik : état des mises à jour, rien d'autre n'est envoyé) ;
 *  - âge des données, avis au-delà de 3 mois ;
 *  - mises à jour programmées la nuit, téléphone en charge et en Wi-Fi.
 */
class MapUpdates(private val app: NavGpsApp) {
    /** État d'une région après vérification. */
    data class Status(
        /** Jours de modifications publiées depuis les données installées (0 = à jour), null si inconnu. */
        val behindDays: Int?,
        /** Date des dernières données publiées. */
        val latest: String,
        /** Les modifications du jour suffisent (extrait gardé sur le téléphone, moins de 4 mois d'écart). */
        val quick: Boolean,
        val error: String? = null,
    )

    @Serializable
    data class NightRequest(val id: String, val roads: Boolean, val map: Boolean)

    private val prefs = app.getSharedPreferences("maj-cartes", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val nightFile = File(app.filesDir, "maj-nuit.json")

    private val _status = MutableStateFlow<Map<String, Status>>(emptyMap())
    val status: StateFlow<Map<String, Status>> = _status
    private val _checking = MutableStateFlow(false)
    val checking: StateFlow<Boolean> = _checking
    private val _night = MutableStateFlow(readNight())
    val night: StateFlow<List<NightRequest>> = _night

    var keepOsm: Boolean
        get() = prefs.getBoolean("keepOsm", true)
        set(v) { prefs.edit().putBoolean("keepOsm", v).apply() }

    val lastCheck: Long get() = prefs.getLong("lastCheck", 0L)

    /** Âge des données d'une région (jours), d'après la date enregistrée. */
    fun ageDays(r: InstalledRegion): Int? = runCatching {
        ChronoUnit.DAYS.between(LocalDate.parse(r.info.date.take(10)), LocalDate.now()).toInt().coerceAtLeast(0)
    }.getOrNull()

    /** Régions de plus de 3 mois. */
    fun oldRegions(): List<InstalledRegion> = app.regions.installed.value.filter { (ageDays(it) ?: 0) > OLD_DAYS }

    /** Avis « cartes anciennes » sur la carte : au plus une fois par mois. */
    fun shouldShowAgeNotice(): Boolean =
        oldRegions().isNotEmpty() && System.currentTimeMillis() - prefs.getLong("ageNotice", 0L) > 30L * 86_400_000
    fun ageNoticeShown() = prefs.edit().putLong("ageNotice", System.currentTimeMillis()).apply()

    fun hasKeptData(r: InstalledRegion) = File(r.dir, "osm/region.osm.pbf").exists() && File(r.dir, "osm/state.txt").exists()
    fun keptMb(r: InstalledRegion) = File(r.dir, "osm/region.osm.pbf").length() / 1_000_000

    /** Vérifie les mises à jour publiées pour toutes les régions installées. */
    suspend fun check(): Map<String, Status> = withContext(Dispatchers.IO) {
        _checking.value = true
        try {
            val out = HashMap<String, Status>()
            val cache = HashMap<String, Result<OsmUpdates.State>>()
            val index = runCatching { app.regionPacks.index(force = true) }.getOrNull()
            for (r in app.regions.installed.value) {
                // Région toute prête sur GitHub : on compare avec la dernière publication
                index?.regions?.get(r.info.id)?.takeIf { it.complete }?.let { e ->
                    val upToDate = app.regionPacks.changed(e, r.dir, listOf("search.db", "junctions.db")).isEmpty()
                    val behind = if (upToDate) 0 else runCatching {
                        ChronoUnit.DAYS.between(LocalDate.parse(r.info.date.take(10)), LocalDate.parse(e.osmDate.take(10))).toInt().coerceAtLeast(1)
                    }.getOrDefault(1)
                    out[r.info.id] = Status(behind, e.osmDate, true)
                    continue
                }
                val sources = r.info.sources.ifEmpty { app.regions.builtin.firstOrNull { it.id == r.info.id }?.sources.orEmpty() }
                if (sources.isEmpty()) continue
                val remote = sources.associateWith { s -> cache.getOrPut(s) { runCatching { OsmUpdates.fetchState(app.http, s) } } }
                val err = remote.values.firstNotNullOfOrNull { it.exceptionOrNull() }
                if (err != null) { out[r.info.id] = Status(null, "", false, "Serveur de mises à jour injoignable"); continue }
                val rs = remote.mapValues { it.value.getOrThrow() }
                val latest = rs.values.minOf { it.date }
                val local = if (hasKeptData(r)) OsmUpdates.readLocal(File(r.dir, "osm/state.txt")) else emptyMap()
                val pending = OsmUpdates.pendingDiffs(local, rs)
                val behind = if (local.isNotEmpty() && rs.keys.all { it in local })
                    rs.maxOf { (s, st) -> (st.sequence - local.getValue(s).sequence).toInt() }.coerceAtLeast(0)
                else runCatching { ChronoUnit.DAYS.between(LocalDate.parse(r.info.date.take(10)), LocalDate.parse(latest)).toInt().coerceAtLeast(0) }.getOrNull()
                out[r.info.id] = Status(behind, latest, pending != null)
            }
            prefs.edit().putLong("lastCheck", System.currentTimeMillis()).apply()
            _status.value = out
            out
        } finally { _checking.value = false }
    }

    fun markUpdated(id: String) = _status.update { m -> m[id]?.let { m + (id to it.copy(behindDays = 0, quick = keepOsm)) } ?: m }

    // ---------- La nuit ----------

    private fun readNight(): List<NightRequest> = runCatching {
        json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(NightRequest.serializer()), nightFile.readText())
    }.getOrDefault(emptyList())

    private fun writeNight(list: List<NightRequest>) {
        if (list.isEmpty()) nightFile.delete()
        else nightFile.writeText(json.encodeToString(kotlinx.serialization.builtins.ListSerializer(NightRequest.serializer()), list))
        _night.value = list
    }

    /** Programme la mise à jour de ces régions cette nuit (à partir de 2 h, en charge et en Wi-Fi). */
    fun scheduleNight(requests: List<NightRequest>) {
        val merged = (_night.value.filter { o -> requests.none { it.id == o.id } } + requests)
        writeNight(merged)
        setAlarm(nextNight())
    }

    fun cancelNight(id: String? = null) {
        val left = if (id == null) emptyList() else _night.value.filter { it.id != id }
        writeNight(left)
        if (left.isEmpty()) alarmManager().cancel(alarmIntent())
    }

    private fun alarmManager() = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    private fun alarmIntent(): PendingIntent = PendingIntent.getBroadcast(app, 7, Intent(app, NightUpdateReceiver::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun nextNight(): Long {
        val c = Calendar.getInstance()
        val now = c.timeInMillis
        c.set(Calendar.HOUR_OF_DAY, NIGHT_START); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        // Entre 2 h et 6 h : dans quelques minutes ; sinon à 2 h la nuit prochaine
        if (hour in NIGHT_START until NIGHT_END) return now + 60_000
        if (c.timeInMillis <= now) c.add(Calendar.DAY_OF_YEAR, 1)
        return c.timeInMillis
    }

    private fun setAlarm(at: Long) {
        val am = alarmManager()
        val exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        // Une alarme exacte autorise le lancement du service de premier plan depuis l'arrière-plan
        if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarmIntent())
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarmIntent())
    }

    /** Réveil nocturne : lance les mises à jour si le téléphone est en charge et en Wi-Fi, sinon réessaie plus tard. */
    internal fun onAlarm() {
        val list = _night.value
        if (list.isEmpty()) return
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        if (!isCharging() || !isUnmetered()) {
            if (hour in NIGHT_START until NIGHT_END - 1) setAlarm(System.currentTimeMillis() + 30 * 60_000L)
            else {
                setAlarm(nextNight())
                notify("Mise à jour des cartes reportée",
                    "Le téléphone n'était pas en charge et en Wi-Fi cette nuit. Nouvel essai la nuit prochaine.", openApp = true)
            }
            return
        }
        val started = runCatching {
            for (q in list) {
                val inst = app.regions.installed.value.firstOrNull { it.info.id == q.id } ?: continue
                val spec = app.regions.builtin.firstOrNull { it.id == q.id }
                val info = if (inst.info.sources.isEmpty() && spec != null) inst.info.copy(sources = spec.sources, ban = spec.ban) else inst.info
                app.regionBuilds.startUpdate(info, RegionBuilder.UpdateOptions(roads = q.roads, map = q.map))
            }
        }
        if (started.isSuccess) writeNight(emptyList())
        else {
            // Android refuse parfois de lancer le travail sans l'application ouverte : on prévient
            setAlarm(nextNight())
            notify("Mise à jour des cartes prête", "Touchez pour la lancer.", openApp = true)
        }
    }

    private fun isCharging(): Boolean {
        val bm = app.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        return bm.isCharging
    }

    private fun isUnmetered(): Boolean {
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun notify(title: String, text: String, openApp: Boolean) {
        val nm = app.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel("maj", "Mises à jour des cartes", NotificationManager.IMPORTANCE_DEFAULT))
        val b = NotificationCompat.Builder(app, "maj").setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title).setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text)).setAutoCancel(true)
        if (openApp) b.setContentIntent(PendingIntent.getActivity(app, 8,
            Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(EXTRA_REGIONS, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        runCatching { nm.notify(77, b.build()) }
    }

    /** À l'ouverture de l'application : une mise à jour programmée en attente peut être lancée tout de suite si les conditions sont réunies. */
    fun resumePendingIfReady() {
        if (_night.value.isEmpty()) return
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        if (hour in NIGHT_START until NIGHT_END) onAlarm() else setAlarm(nextNight())
    }

    companion object {
        const val OLD_DAYS = 90
        const val NIGHT_START = 2
        const val NIGHT_END = 6
        const val EXTRA_REGIONS = "open_regions"
    }
}

class NightUpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as NavGpsApp
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) app.mapUpdates.resumePendingIfReady()
        else app.mapUpdates.onAlarm()
    }
}

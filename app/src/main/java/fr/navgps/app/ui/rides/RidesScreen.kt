package fr.navgps.app.ui.rides

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.DirectionsBike
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import fr.navgps.app.NavGpsApp
import fr.navgps.app.data.AppSettings
import fr.navgps.app.navigation.Format
import fr.navgps.app.ride.Ride
import fr.navgps.app.ride.RideRecorderService
import fr.navgps.app.ride.RideStore
import fr.navgps.app.ui.components.AppBackground
import fr.navgps.app.ui.components.GlassPanel
import fr.navgps.app.ui.theme.NavColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/** Mes sorties à vélo : démarrer / arrêter l'enregistrement, chiffres en direct, sorties passées. */
@Composable
fun RidesScreen(onBack: () -> Unit, onOpen: (String) -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as NavGpsApp
    val settings by app.settings.settings.collectAsState(initial = AppSettings())
    val live by RideRecorderService.live.collectAsState()
    val finished by RideRecorderService.finished.collectAsState()
    var rides by remember { mutableStateOf<List<Ride>>(emptyList()) }
    var refresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(refresh, live == null, finished) {
        rides = withContext(Dispatchers.IO) { RideStore(File(app.filesDir, "sorties")).list() }
    }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(live != null) { while (live != null) { delay(1000); tick++ } }

    val start = { RideRecorderService.start(context, settings.bikeSetup) }
    val perms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r[Manifest.permission.ACCESS_FINE_LOCATION] == true) start()
    }
    fun requestStart() {
        val need = buildList {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED)
                add(Manifest.permission.ACCESS_FINE_LOCATION)
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (need.isEmpty() || ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED && need.size == 1 && need[0] == Manifest.permission.POST_NOTIFICATIONS) {
            if (need.isNotEmpty()) perms.launch(need.toTypedArray())
            start()
        } else perms.launch(need.toTypedArray())
    }

    AppBackground(dim = 0.85f) {
        LazyColumn(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Retour", tint = NavColors.Cyan) }
                    Text("Mes sorties à vélo", style = MaterialTheme.typography.headlineMedium)
                }
            }
            item {
                GlassPanel(Modifier.fillMaxWidth(), padding = 18.dp) {
                    val lr = live
                    if (lr == null) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Enregistrez votre trajet réel : vitesses, pauses, dénivelé, puissance et calories sont calculés à l'arrivée.",
                            color = NavColors.TextDim, style = MaterialTheme.typography.bodyMedium)
                        Button(onClick = ::requestStart, colors = ButtonDefaults.buttonColors(containerColor = NavColors.Success),
                            modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.AutoMirrored.Filled.DirectionsBike, null)
                            Spacer(Modifier.width(8.dp))
                            Text("Démarrer une sortie")
                        }
                        Text("L'enregistrement continue écran éteint. Les trajets guidés à vélo sont enregistrés automatiquement" +
                            (if (settings.autoRecordBike) "." else " si vous l'activez dans Réglages > Vélo."),
                            color = NavColors.TextDim, style = MaterialTheme.typography.bodySmall)
                    } else Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(12.dp).clip(CircleShape).background(NavColors.Danger))
                            Spacer(Modifier.width(8.dp))
                            Text("Enregistrement en cours", style = MaterialTheme.typography.titleMedium)
                        }
                        @Suppress("UNUSED_EXPRESSION") tick
                        val elapsed = System.currentTimeMillis() - lr.startMs
                        Row(Modifier.fillMaxWidth()) {
                            Big("Durée", clock(elapsed), Modifier.weight(1f))
                            Big("Distance", "%.2f km".format(Locale.FRANCE, lr.distanceM / 1000), Modifier.weight(1f))
                        }
                        Row(Modifier.fillMaxWidth()) {
                            Big("Vitesse", "%.0f km/h".format(lr.speedKmh), Modifier.weight(1f))
                            Big("Pointe", "%.0f km/h".format(lr.maxKmh), Modifier.weight(1f))
                        }
                        val noFix = lr.lastFixMs == 0L || System.currentTimeMillis() - lr.lastFixMs > 15_000
                        Text(if (noFix) "En attente du GPS…" else "${lr.points} points GPS" + if (lr.barometer) " · baromètre actif (dénivelé précis)" else "",
                            color = if (noFix) NavColors.Amber else NavColors.TextDim, style = MaterialTheme.typography.bodySmall)
                        Button(onClick = { RideRecorderService.stop(context) }, colors = ButtonDefaults.buttonColors(containerColor = NavColors.Danger),
                            modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Filled.Stop, null); Spacer(Modifier.width(8.dp)); Text("Arrêter et analyser")
                        }
                    }
                }
            }
            // À l'arrêt : ouvrir directement l'analyse de la sortie qui vient de finir
            if (rides.isEmpty() && live == null) item {
                Text("Aucune sortie enregistrée pour l'instant.", color = NavColors.TextDim)
            }
            items(rides.filter { it.id != live?.id }, key = { it.id }) { r -> RideRow(r) { onOpen(r.id) } }
        }
    }
    var lastFinished by remember { mutableStateOf(finished) }
    LaunchedEffect(finished) {
        val f = finished
        if (f != null && f != lastFinished) { lastFinished = f; refresh++; onOpen(f) }
    }
}

@Composable
private fun RideRow(r: Ride, onClick: () -> Unit) {
    GlassPanel(Modifier.fillMaxWidth().clickable(onClick = onClick), padding = 14.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(r.name.ifBlank { "Sortie du " + date(r.startMs) }, style = MaterialTheme.typography.titleMedium)
            val parts = listOfNotNull(
                "%.1f km".format(Locale.FRANCE, r.distanceM / 1000),
                r.movingMs.takeIf { it > 0 }?.let { Format.durationShort(it) + " en roulant" },
                r.gainM.takeIf { it > 0 }?.let { "D+ %.0f m".format(it) },
                r.kcal.takeIf { it > 0 }?.let { "%.0f kcal".format(it) },
            )
            Text(parts.joinToString(" · "), color = NavColors.TextDim, style = MaterialTheme.typography.bodyMedium)
            if (r.name.isNotBlank()) Text(date(r.startMs), color = NavColors.TextDim, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
internal fun Big(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, color = NavColors.TextDim, style = MaterialTheme.typography.labelMedium)
        Text(value, style = MaterialTheme.typography.titleLarge)
    }
}

internal fun clock(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d h %02d".format(s / 3600, s / 60 % 60) else "%d min %02d s".format(s / 60, s % 60)
}

internal fun date(ms: Long): String = java.text.SimpleDateFormat("EEEE d MMMM yyyy 'à' HH'h'mm", Locale.FRANCE).format(java.util.Date(ms))

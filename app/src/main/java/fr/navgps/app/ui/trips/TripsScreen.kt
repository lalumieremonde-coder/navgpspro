package fr.navgps.app.ui.trips

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import fr.navgps.app.NavGpsApp
import fr.navgps.app.data.TableIO
import fr.navgps.app.data.TripLog
import fr.navgps.app.data.TripRecord
import fr.navgps.app.navigation.Format
import fr.navgps.app.roadbook.RoadbookExport
import fr.navgps.app.ui.components.AppBackground
import fr.navgps.app.ui.components.GlassPanel
import fr.navgps.app.ui.theme.NavColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Journal des trajets : liste, totaux, export Excel / CSV (trajets + historique des destinations), import. */
@Composable
fun TripsScreen(onBack: () -> Unit, onOpenMap: () -> Unit = onBack) {
    val context = LocalContext.current
    val app = context.applicationContext as NavGpsApp
    val trips by app.tripLog.trips.collectAsState()
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    // Tracés d'un guidage interrompu (application fermée en route) : repris dans le journal
    var tracksTick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        val n = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { app.tripTracks.recoverInto(app.tripLog) }.getOrDefault(0) }
        if (n > 0) tracksTick++
    }
    val day = remember { SimpleDateFormat("EEEE d MMMM yyyy", Locale.FRANCE) }
    val hour = remember { SimpleDateFormat("HH:mm", Locale.FRANCE) }

    fun export(excel: Boolean) {
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val t = TripLog.tripsTable(app.tripLog.trips.value)
                    val h = TripLog.historyTable(app.places.data.value.history)
                    val stamp = SimpleDateFormat("yyyy-MM-dd", Locale.FRANCE).format(Date())
                    if (excel) {
                        listOf(RoadbookExport.save(context, TableIO.toXlsx(listOf(t, h)), "NavGPS Pro - trajets et historique - $stamp.xlsx",
                            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                    } else listOf(
                        RoadbookExport.save(context, TableIO.toCsv(t), "NavGPS Pro - trajets - $stamp.csv", "text/csv"),
                        RoadbookExport.save(context, TableIO.toCsv(h), "NavGPS Pro - historique - $stamp.csv", "text/csv"),
                    )
                }
            }
            result.onSuccess { files ->
                message = (if (files.all { it.savedToDownloads }) "Enregistré dans Téléchargements › NavGPSPro :\n" else "Fichier prêt :\n") +
                    files.joinToString("\n") { "• " + it.name }
                runCatching {
                    val f = files.first()
                    val intent = if (files.size == 1) RoadbookExport.shareIntent(f)
                    else android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND_MULTIPLE).setType("text/csv")
                        .putParcelableArrayListExtra(android.content.Intent.EXTRA_STREAM, ArrayList(files.map { it.shareUri }))
                        .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION), "Partager")
                    context.startActivity(intent)
                }
            }.onFailure { message = "Export impossible : ${it.message}" }
        }
    }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            message = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                    val isZip = bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()
                    val tables = if (isZip) TableIO.fromXlsx(bytes) else listOf(TableIO.fromCsv(bytes))
                    var nTrips = 0; var nPlaces = 0; var recognized = false
                    for (t in tables) {
                        val tr = TripLog.tripsFrom(t)
                        if (tr.isNotEmpty()) { recognized = true; nTrips += app.tripLog.merge(tr); continue }
                        val hp = TripLog.historyFrom(t)
                        if (hp.isNotEmpty()) { recognized = true; nPlaces += app.places.importHistory(hp) }
                    }
                    if (!recognized) "Aucun trajet ni lieu reconnu dans ce fichier (il faut les colonnes d'un export NavGPS Pro)."
                    else "Import terminé : $nTrips trajet${if (nTrips > 1) "s" else ""} et $nPlaces lieu${if (nPlaces > 1) "x" else ""} ajoutés (les doublons sont ignorés)."
                }.getOrElse { "Import impossible : ${it.message}" }
            }
        }
    }

    AppBackground(dim = 0.85f) {
        LazyColumn(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Retour", tint = NavColors.Cyan) }
                    Text("Mes trajets", style = MaterialTheme.typography.headlineMedium)
                }
            }
            item {
                GlassPanel(Modifier.fillMaxWidth(), padding = 16.dp) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val km = trips.sumOf { it.distanceMeters } / 1000
                        val ms = trips.sumOf { it.durationMs }
                        Text("${trips.size} trajet${if (trips.size > 1) "s" else ""} · ${"%.0f".format(Locale.FRANCE, km)} km · ${Format.durationShort(ms)}",
                            color = NavColors.Text, style = MaterialTheme.typography.titleMedium)
                        Text("Chaque trajet guidé est noté ici automatiquement (pas les simulations).", color = NavColors.TextDim,
                            style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { export(true) }, modifier = Modifier.weight(1f)) { Text("Export Excel") }
                            OutlinedButton(onClick = { export(false) }, modifier = Modifier.weight(1f)) { Text("Export CSV") }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = {
                                importer.launch(arrayOf("text/csv", "text/comma-separated-values", "text/plain", "application/csv",
                                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "application/vnd.ms-excel", "application/octet-stream"))
                            }, modifier = Modifier.weight(1f)) { Text("Importer…") }
                            if (trips.isNotEmpty()) OutlinedButton(onClick = { confirmClear = true }, modifier = Modifier.weight(1f)) { Text("Tout effacer") }
                        }
                        Text("L'export contient les trajets et l'historique des destinations.", color = NavColors.TextDim, style = MaterialTheme.typography.bodySmall)
                        message?.let { Text(it, color = NavColors.Cyan, style = MaterialTheme.typography.bodyMedium) }
                    }
                }
            }
            if (trips.isEmpty()) item {
                Text("Aucun trajet pour l'instant.", color = NavColors.TextDim, modifier = Modifier.padding(8.dp))
            }
            items(trips, key = { it.startedAt }) { t ->
                val title = "${t.from} → ${t.to}"
                val hasTrack = remember(t.startedAt, tracksTick) { app.tripTracks.exists(t.startedAt) }
                var report by remember(t.startedAt) { mutableStateOf<fr.navgps.app.data.TrackReport?>(null) }
                LaunchedEffect(t.startedAt, hasTrack) {
                    report = if (!hasTrack) null else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                        app.tripTracks.load(t.startedAt)?.let { runCatching { fr.navgps.app.data.TrackAnalysis.analyse(it) }.getOrNull() }
                    }
                }
                TripRow(t, day, hour, hasTrack = hasTrack, report = report,
                    onShow = { app.trackRequest.value = Triple("voir", t.startedAt, title); onOpenMap() },
                    onReplay = { app.trackRequest.value = Triple("rejouer", t.startedAt, title); onOpenMap() },
                ) { app.tripLog.remove(t); app.tripTracks.delete(t.startedAt) }
            }
            item { androidx.compose.foundation.layout.Spacer(Modifier.padding(12.dp)) }
        }
    }
    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        containerColor = NavColors.Night,
        title = { Text("Effacer tout le journal ?") },
        text = { Text("Les ${trips.size} trajets seront supprimés du téléphone. Pensez à les exporter avant si vous voulez les garder.") },
        confirmButton = { TextButton(onClick = { app.tripLog.clear(); app.tripTracks.clear(); confirmClear = false }) { Text("Effacer", color = NavColors.Danger) } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Annuler") } },
    )
}

@Composable
private fun TripRow(t: TripRecord, day: SimpleDateFormat, hour: SimpleDateFormat, hasTrack: Boolean = false, report: fr.navgps.app.data.TrackReport? = null,
                    onShow: () -> Unit = {}, onReplay: () -> Unit = {}, onDelete: () -> Unit) {
    GlassPanel(Modifier.fillMaxWidth(), padding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(day.format(Date(t.startedAt)).replaceFirstChar { it.uppercase() } + " · ${hour.format(Date(t.startedAt))} → ${hour.format(Date(t.endedAt))}",
                    color = NavColors.Cyan, style = MaterialTheme.typography.labelLarge)
                Text("${t.from} → ${t.to}", color = NavColors.Text, style = MaterialTheme.typography.titleMedium, maxLines = 2)
                Text("${Format.distanceShort(t.distanceMeters)} · ${Format.durationShort(t.durationMs)} · ${"%.0f".format(Locale.FRANCE, t.avgKmh)} km/h de moyenne · max ${t.maxKmh} km/h" +
                    if (!t.arrived) " · interrompu" else "", color = NavColors.TextDim, style = MaterialTheme.typography.bodySmall)
                // Trajet GPS enregistré (depuis 1.10) : le voir sur la carte ou le rejouer en simulation
                if (hasTrack) {
                    report?.let { Text(fr.navgps.app.ui.map.TrackReportText.short(it), color = NavColors.Amber, style = MaterialTheme.typography.bodySmall) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                        OutlinedButton(onClick = onShow) { Text("Carte et bilan") }
                        OutlinedButton(onClick = onReplay) { Text("Rejouer", color = NavColors.Orange) }
                    }
                } else Text("Pas de tracé GPS : il est enregistré pour les trajets guidés faits à partir de la version 1.10.",
                    color = NavColors.TextDim, style = MaterialTheme.typography.bodySmall)
            }
            IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, "Supprimer", tint = NavColors.TextDim) }
        }
    }
}

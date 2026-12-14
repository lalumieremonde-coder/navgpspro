package fr.navgps.app.ui.rides

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import fr.navgps.app.NavGpsApp
import fr.navgps.app.navigation.Format
import fr.navgps.app.ride.Ride
import fr.navgps.app.ride.RideAnalysis
import fr.navgps.app.ride.RidePoint
import fr.navgps.app.ride.RideStats
import fr.navgps.app.ride.RideStore
import fr.navgps.app.ride.TerrainSampler
import fr.navgps.app.ride.Wind
import fr.navgps.app.ui.components.AppBackground
import fr.navgps.app.ui.components.GlassPanel
import fr.navgps.app.ui.theme.NavColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * Analyse d'une sortie : durée, pauses, vitesses, dénivelé, puissance, calories, courbes.
 * Vent, température et réglages du vélo se modifient ici ; l'analyse est refaite aussitôt.
 */
@Composable
fun RideDetailScreen(id: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as NavGpsApp
    val store = remember { RideStore(File(app.filesDir, "sorties")) }
    val scope = rememberCoroutineScope()
    var ride by remember { mutableStateOf<Ride?>(null) }
    var points by remember { mutableStateOf<List<RidePoint>?>(null) }
    var terrain by remember { mutableStateOf<((Double, Double) -> Double?)?>(null) }
    var stats by remember { mutableStateOf<RideStats?>(null) }
    var computing by remember { mutableStateOf(true) }
    var showSetup by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    LaunchedEffect(id) {
        withContext(Dispatchers.IO) {
            ride = store.get(id)
            points = store.readPoints(id)
            val sampler = TerrainSampler(app.regions.installed.value.map { it.terrain })
            terrain = if (sampler.available) { la, lo -> synchronized(sampler) { sampler.elevation(la, lo) } } else null
        }
    }
    // Nouvelle analyse à chaque changement de réglage (après une courte pause de saisie)
    LaunchedEffect(ride, points, terrain) {
        val r = ride ?: return@LaunchedEffect
        val p = points ?: return@LaunchedEffect
        computing = true
        delay(250)
        val s = withContext(Dispatchers.Default) { RideAnalysis.analyze(p, r.setup, r.wind, r.temperatureC, terrain) }
        stats = s
        computing = false
        if (s != null) {
            val upd = r.copy(distanceM = s.distanceM, movingMs = s.movingMs, gainM = s.elevationGain, kcal = s.kcal,
                endMs = if (r.endMs == 0L) p.lastOrNull()?.t ?: 0L else r.endMs)
            if (upd != r) withContext(Dispatchers.IO) { store.save(upd) }
        }
    }
    fun update(f: (Ride) -> Ride) { ride = ride?.let(f) }

    AppBackground(dim = 0.85f) {
        LazyColumn(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Retour", tint = NavColors.Cyan) }
                    Column(Modifier.weight(1f)) {
                        Text(ride?.name?.ifBlank { null } ?: "Sortie à vélo", style = MaterialTheme.typography.titleLarge)
                        ride?.let { Text(date(it.startMs), color = NavColors.TextDim, style = MaterialTheme.typography.bodySmall) }
                    }
                    IconButton(onClick = {
                        val r = ride ?: return@IconButton
                        val p = points ?: return@IconButton
                        scope.launch {
                            val f = withContext(Dispatchers.IO) {
                                val name = "Sortie velo " + java.text.SimpleDateFormat("yyyy-MM-dd HH'h'mm", Locale.FRANCE).format(java.util.Date(r.startMs)) + ".gpx"
                                fr.navgps.app.roadbook.RoadbookExport.save(context, RideStore.gpx(r, p).toByteArray(), name, "application/gpx+xml")
                            }
                            context.startActivity(android.content.Intent.createChooser(
                                android.content.Intent(android.content.Intent.ACTION_SEND).setType("application/gpx+xml")
                                    .putExtra(android.content.Intent.EXTRA_STREAM, f.shareUri)
                                    .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION), "Partager la trace GPX"))
                        }
                    }) { Icon(Icons.Filled.Share, "Exporter la trace (GPX)", tint = NavColors.Sky) }
                    IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Filled.Delete, "Supprimer", tint = NavColors.Danger) }
                }
            }
            val s = stats
            if (s == null) item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (computing) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = NavColors.Cyan); Spacer(Modifier.width(10.dp)) }
                    Text(if (computing) "Analyse de la sortie…" else "Trop peu de points GPS pour analyser cette sortie.", color = NavColors.TextDim)
                }
            } else {
                item {
                    Panel("Trajet") {
                        Row { Big("Distance", "%.2f km".format(Locale.FRANCE, s.distanceM / 1000), Modifier.weight(1f)); Big("Durée totale", Format.durationShort(s.totalMs), Modifier.weight(1f)) }
                        Row { Big("En roulant", Format.durationShort(s.movingMs), Modifier.weight(1f)); Big("Pauses", if (s.pauses.isEmpty()) "aucune" else "${s.pauses.size} · ${Format.durationShort(s.totalMs - s.movingMs)}", Modifier.weight(1f)) }
                    }
                }
                item {
                    Panel("Vitesses") {
                        Row { Big("Moyenne en roulant", kmh(s.avgMovingKmh), Modifier.weight(1f)); Big("Moyenne générale", kmh(s.avgOverallKmh), Modifier.weight(1f)) }
                        Row { Big("Pointe", kmh(s.maxKmh), Modifier.weight(1f)); Big("Minimale en roulant", kmh(s.minMovingKmh), Modifier.weight(1f)) }
                        Note("Pointe : vitesse lissée sur quelques secondes (sans les sauts du GPS). Minimale : la plus faible moyenne sur 30 s hors pauses.")
                    }
                }
                item {
                    Panel("Relief") {
                        Row { Big("Dénivelé +", "%.0f m".format(s.elevationGain), Modifier.weight(1f)); Big("Dénivelé −", "%.0f m".format(s.elevationLoss), Modifier.weight(1f)) }
                        Row { Big("Altitude", "%.0f – %.0f m".format(s.minElevation, s.maxElevation), Modifier.weight(1f)); Big("Pente maxi", "%.0f %%".format(s.maxGradePercent), Modifier.weight(1f)) }
                        Note("Altitude : ${s.elevationSource.label}.")
                    }
                }
                item {
                    Panel("Puissance et énergie") {
                        Row { Big("Moyenne", watts(s.avgPowerW), Modifier.weight(1f)); Big("En pédalant", watts(s.avgPedalingPowerW), Modifier.weight(1f)) }
                        Row { Big("Normalisée", watts(s.normalizedPowerW), Modifier.weight(1f)); Big("Maxi (5 s)", watts(s.maxPowerW), Modifier.weight(1f)) }
                        Row { Big("Rapport poids", "%.1f W/kg".format(Locale.FRANCE, s.wPerKg), Modifier.weight(1f)); Big("Travail", "%.0f kJ".format(s.riderKj), Modifier.weight(1f)) }
                        Row { Big("Calories dépensées", "%.0f kcal".format(s.kcal), Modifier.weight(1f))
                            if (s.motorKj > 0) Big("Apport du moteur", "%.0f kJ".format(s.motorKj), Modifier.weight(1f)) else Spacer(Modifier.weight(1f)) }
                        val r = ride
                        if (r != null && r.wind.speedKmh > 0) Note(
                            if (s.windEffectW >= 0) "Le vent vous a coûté en moyenne %.0f W (par rapport à un air calme).".format(s.windEffectW)
                            else "Le vent vous a aidé de %.0f W en moyenne.".format(-s.windEffectW))
                        Note("Puissance estimée par le calcul (poids, pente, roulement, air, accélérations), sans capteur de puissance : comptez ±10 à 15 %. Calories : travail ÷ rendement musculaire de 24 %.")
                    }
                }
                item { Panel("Altitude (m)") { Chart(s.samples.map { it.km to it.elevation }, NavColors.Success, fill = true) } }
                item { Panel("Vitesse (km/h)") { Chart(s.samples.map { it.km to it.speedKmh }, NavColors.Cyan) } }
                item { Panel("Puissance (W, moyenne 5 s)") { Chart(s.samples.map { it.km to it.powerW }, NavColors.Amber) } }
                if (s.pauses.isNotEmpty()) item {
                    Panel("Pauses") {
                        s.pauses.forEach { p ->
                            val c = java.util.Calendar.getInstance().apply { timeInMillis = p.startMs }
                            Text("%02dh%02d · %s".format(c.get(java.util.Calendar.HOUR_OF_DAY), c.get(java.util.Calendar.MINUTE), Format.durationShort(p.durationMs)),
                                style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
            ride?.let { r ->
                item {
                    Panel("Conditions de la sortie") {
                        Text(if (r.wind.speedKmh <= 0) "Vent : calme" else "Vent : %.0f km/h, venant du %s".format(r.wind.speedKmh, Wind.name(r.wind.fromDeg).let { d -> d.replaceFirstChar { it.lowercase() } }),
                            style = MaterialTheme.typography.bodyMedium)
                        Slider(value = r.wind.speedKmh.toFloat(), onValueChange = { v -> update { it.copy(wind = it.wind.copy(speedKmh = Math.round(v).toDouble())) } },
                            valueRange = 0f..70f, colors = SliderDefaults.colors(thumbColor = NavColors.Sky, activeTrackColor = NavColors.Sky))
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Wind.DIRECTIONS.forEach { (name, deg) ->
                                FilterChip(selected = r.wind.speedKmh > 0 && r.wind.fromDeg == deg, onClick = { update { it.copy(wind = it.wind.copy(fromDeg = deg)) } },
                                    label = { Text(name) })
                            }
                        }
                        Note("Direction d'où vient le vent (comme dans la météo). Le calcul prend, à chaque instant, la part du vent de face ou de dos selon votre direction.")
                        Text("Température : %.0f °C".format(r.temperatureC), style = MaterialTheme.typography.bodyMedium)
                        Slider(value = r.temperatureC.toFloat(), onValueChange = { v -> update { it.copy(temperatureC = Math.round(v).toDouble()) } },
                            valueRange = -10f..40f, colors = SliderDefaults.colors(thumbColor = NavColors.Sky, activeTrackColor = NavColors.Sky))
                    }
                }
                item {
                    GlassPanel(Modifier.fillMaxWidth(), padding = 16.dp) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(Modifier.fillMaxWidth().clickable { showSetup = !showSetup }, verticalAlignment = Alignment.CenterVertically) {
                                Text("VÉLO ET CYCLISTE DE CETTE SORTIE", style = MaterialTheme.typography.labelSmall, color = NavColors.Cyan, modifier = Modifier.weight(1f))
                                Icon(if (showSetup) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null, tint = NavColors.Cyan)
                            }
                            if (showSetup) BikeSetupEditor(r.setup) { s2 -> update { it.copy(setup = s2) } }
                            else Text("%.0f kg + vélo %.0f kg · %s · %s".format(r.setup.riderKg, r.setup.bikeKg, r.setup.wheel.label.substringBefore(" ("), r.setup.position.label.substringBefore(" (")),
                                color = NavColors.TextDim, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        containerColor = NavColors.Navy,
        title = { Text("Supprimer cette sortie ?") },
        text = { Text("La trace et son analyse seront effacées.") },
        confirmButton = { TextButton(onClick = { confirmDelete = false; scope.launch { withContext(Dispatchers.IO) { store.delete(id) }; onBack() } }) { Text("Supprimer", color = NavColors.Danger) } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Annuler", color = NavColors.Sky) } },
    )
}

private fun kmh(v: Double) = "%.1f km/h".format(Locale.FRANCE, v)
private fun watts(v: Double) = "%.0f W".format(v)

@Composable
private fun Panel(title: String, content: @Composable () -> Unit) {
    GlassPanel(Modifier.fillMaxWidth(), padding = 16.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title.uppercase(), style = MaterialTheme.typography.labelSmall, color = NavColors.Cyan)
            content()
        }
    }
}

@Composable
private fun Note(t: String) = Text(t, color = NavColors.TextDim, style = MaterialTheme.typography.bodySmall)

/** Courbe simple en fonction de la distance, avec les valeurs mini et maxi. */
@Composable
private fun Chart(data: List<Pair<Double, Double>>, color: Color, fill: Boolean = false) {
    if (data.size < 2) { Note("Pas assez de données."); return }
    val minY = data.minOf { it.second }; val maxY = data.maxOf { it.second }
    val maxX = data.last().first.coerceAtLeast(0.01)
    Column {
        Row { Text("%.0f".format(maxY), color = NavColors.TextDim, style = MaterialTheme.typography.labelSmall) }
        Canvas(Modifier.fillMaxWidth().height(120.dp)) {
            val span = (maxY - minY).takeIf { it > 1e-6 } ?: 1.0
            fun pt(x: Double, y: Double) = Offset((x / maxX * size.width).toFloat(), (size.height - (y - minY) / span * size.height).toFloat())
            val path = Path().apply { data.forEachIndexed { i, (x, y) -> val o = pt(x, y); if (i == 0) moveTo(o.x, o.y) else lineTo(o.x, o.y) } }
            if (fill) {
                val area = Path().apply { addPath(path); lineTo(size.width, size.height); lineTo(0f, size.height); close() }
                drawPath(area, color.copy(alpha = 0.25f))
            }
            drawPath(path, color, style = Stroke(width = 2.5f))
            drawLine(NavColors.GlassBorder, Offset(0f, size.height), Offset(size.width, size.height))
        }
        Row(Modifier.fillMaxWidth()) {
            Text("%.0f".format(minY), color = NavColors.TextDim, style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
            Text("%.1f km".format(Locale.FRANCE, maxX), color = NavColors.TextDim, style = MaterialTheme.typography.labelSmall)
        }
    }
}

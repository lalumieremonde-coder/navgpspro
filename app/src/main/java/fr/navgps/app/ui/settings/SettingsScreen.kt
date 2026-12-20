package fr.navgps.app.ui.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.DirectionsBike
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.navgps.app.NavGpsApp
import fr.navgps.app.data.AppSettings
import fr.navgps.app.map.CarIcon
import fr.navgps.app.routing.TravelMode
import fr.navgps.app.ui.components.AppBackground
import fr.navgps.app.ui.components.GlassPanel
import fr.navgps.app.ui.theme.NavColors
import fr.navgps.app.voice.VoiceCatalog
import fr.navgps.app.data.CatalogUrl
import fr.navgps.app.voice.VoiceInfo
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(onBack: () -> Unit, onOpenTrips: () -> Unit = {}) {
    val app = LocalContext.current.applicationContext as NavGpsApp
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    val s by app.settings.settings.collectAsState(initial = AppSettings())
    val installedVoices by app.voiceStore.installed.collectAsState()
    val progress by app.voiceStore.progress.collectAsState()
    var voiceError by remember { mutableStateOf<String?>(null) }

    AppBackground(dim = 0.85f) {
        LazyColumn(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Retour", tint = NavColors.Cyan) }
                    Text("Réglages", style = MaterialTheme.typography.headlineMedium)
                }
            }
            // --- Journal des trajets ---
            item {
                GlassPanel(Modifier.fillMaxWidth().clickable(onClick = onOpenTrips), padding = 18.dp, elevation = 8.dp) {
                    Column {
                        Text("Mes trajets", style = MaterialTheme.typography.titleMedium, color = NavColors.Text)
                        Text("Journal des trajets (date, heures, distance, durée), export et import Excel / CSV ›",
                            color = NavColors.Cyan, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            // --- Véhicule ---
            item {
                Section("Votre véhicule") {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(CarIcon.entries) { icon ->
                            CarTile(icon, selected = icon == s.carIcon) { scope.launch { app.settings.setCarIcon(icon) } }
                        }
                    }
                }
            }
            // --- Ma voiture : consommation et coût ---
            item {
                var editing by remember { mutableStateOf(false) }
                Section("Ma voiture (consommation et coût)") {
                    val v = s.vehicle
                    if (v == null) Text("Indiquez votre voiture pour voir, pour chaque itinéraire, les litres consommés et le prix du trajet.",
                        color = NavColors.TextDim, style = MaterialTheme.typography.bodyMedium)
                    else {
                        Text(v.name.ifBlank { v.category.label }, style = MaterialTheme.typography.titleMedium)
                        Text("${v.energy.label} · ${v.category.label} · " +
                            "%.1f ${v.energy.unit}/100 km".format(java.util.Locale.FRANCE, v.mixed) + if (v.isEstimated) " (estimation)" else " (officielle)",
                            color = NavColors.TextDim, style = MaterialTheme.typography.bodyMedium)
                    }
                    Text(if (v == null) "Renseigner ma voiture" else "Modifier", color = NavColors.Orange, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clickable { editing = true }.padding(vertical = 6.dp))
                }
                if (editing) VehicleDialog(s.vehicle, onSave = { nv -> scope.launch { app.settings.setVehicle(nv) }; editing = false },
                    onDismiss = { editing = false })
            }
            // --- Péages : tarif moyen pour estimer le prix ---
            item {
                Section("Péages (estimation du prix)") {
                    Text("Tarif moyen : %.3f €/km".format(java.util.Locale.FRANCE, s.tollRatePerKm), style = MaterialTheme.typography.titleMedium)
                    Text("Il n'existe pas de tarifs de péage libres d'accès : le prix est estimé avec ce tarif et les kilomètres payants. " +
                        "Voiture en France : environ 0,10 à 0,13 €/km (classe 1). Moto : environ 0,07 €/km.",
                        color = NavColors.TextDim, style = MaterialTheme.typography.bodyMedium)
                    Slider(
                        value = s.tollRatePerKm, onValueChange = { v -> scope.launch { app.settings.setTollRate(Math.round(v * 200) / 200f) } },
                        valueRange = 0.05f..0.25f, steps = 39,
                        colors = SliderDefaults.colors(thumbColor = NavColors.Amber, activeTrackColor = NavColors.Amber),
                    )
                }
            }
            // --- Mode par défaut ---
            item {
                Section("Mode de déplacement par défaut") {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        TravelMode.entries.forEach { m ->
                            val sel = m == s.defaultMode
                            Row(
                                Modifier.weight(1f).clip(RoundedCornerShape(16.dp))
                                    .background(if (sel) NavColors.Electric.copy(alpha = 0.22f) else NavColors.Surface)
                                    .border(1.5.dp, if (sel) NavColors.Cyan else NavColors.GlassBorder, RoundedCornerShape(16.dp))
                                    .clickable { scope.launch { app.settings.setDefaultMode(m) } }.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(when (m) { TravelMode.CAR -> Icons.Filled.DirectionsCar; TravelMode.FOOT -> Icons.AutoMirrored.Filled.DirectionsWalk; TravelMode.BIKE -> Icons.AutoMirrored.Filled.DirectionsBike }, null,
                                    tint = if (sel) NavColors.Cyan else NavColors.TextDim)
                                Spacer(Modifier.width(8.dp))
                                Text(m.label)
                            }
                        }
                    }
                }
            }
            // --- Vélo ---
            item {
                Section("Vélo") {
                    val b = s.bike
                    Text("Vitesse moyenne sur le plat : ${b.speedKmh} km/h", style = MaterialTheme.typography.titleMedium)
                    Slider(
                        value = b.speedKmh.toFloat(), onValueChange = { v -> scope.launch { app.settings.setBike(b.copy(speedKmh = Math.round(v))) } },
                        valueRange = 8f..35f, steps = 26,
                        colors = SliderDefaults.colors(thumbColor = NavColors.Amber, activeTrackColor = NavColors.Amber),
                    )
                    Text("La durée tient compte du relief : bien plus lent en montée, un peu plus rapide en descente, et du revêtement.",
                        color = NavColors.TextDim, style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(8.dp))
                    Text("Type de vélo", style = MaterialTheme.typography.titleMedium)
                    fr.navgps.app.routing.BikeType.entries.forEach { t ->
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { scope.launch { app.settings.setBike(b.copy(type = t)) } }.padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.material3.RadioButton(selected = b.type == t, onClick = { scope.launch { app.settings.setBike(b.copy(type = t)) } })
                            Text(t.label)
                        }
                    }
                    ToggleRow("Éviter les fortes montées", b.avoidHills, "Préfère un détour plus plat quand il existe.") { v ->
                        scope.launch { app.settings.setBike(b.copy(avoidHills = v)) }
                    }
                    ToggleRow("Enregistrer les trajets guidés à vélo", s.autoRecordBike, "Pour l'analyse de performance (Mes sorties à vélo).") { v ->
                        scope.launch { app.settings.setAutoRecordBike(v) }
                    }
                }
            }
            item {
                Section("Cycliste et vélo (analyse des sorties)") {
                    Text("Ces valeurs servent à calculer la puissance et les calories de vos sorties.",
                        color = NavColors.TextDim, style = MaterialTheme.typography.bodySmall)
                    fr.navgps.app.ui.rides.BikeSetupEditor(s.bikeSetup) { v -> scope.launch { app.settings.setBikeSetup(v) } }
                }
            }
            // --- Itinéraires et navigation ---
            item {
                Section("Itinéraires et navigation") {
                    ToggleRow("Grands axes en priorité", s.mainRoads, "Évite de couper par les petites routes et les villages. Calcul un peu plus long sur les grands trajets.") { v ->
                        scope.launch { app.settings.setMainRoads(v) }
                    }
                    ToggleRow("Zoom automatique selon la vitesse", s.autoZoom, "Vue plus large sur route rapide, plus proche en ville.") { v -> scope.launch { app.settings.setAutoZoom(v) } }
                    ToggleRow("Nord en haut", s.northUp, "Sinon, la carte tourne dans le sens de la marche.") { v -> scope.launch { app.settings.setNorthUp(v) } }
                    ToggleRow("Alertes radars", s.cameraAlerts, "Bip, annonce vocale et bandeau d'avertissement, bien avant le radar.") { v -> scope.launch { app.settings.setCameraAlerts(v) } }
                    ToggleRow("Zones de danger (obligatoire en France)", s.dangerZones,
                        "La loi française interdit de signaler l'emplacement exact des radars : NavGPS annonce alors une zone de danger " +
                            "(4 km sur autoroute, 2 km sur route, 300 m en ville). Désactivez seulement à l'étranger, là où c'est autorisé.") { v ->
                        scope.launch { app.settings.setDangerZones(v) }
                    }
                    Text("Alerte de vitesse", style = MaterialTheme.typography.bodyLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(-1 to "Non", 0 to "Dès 1 km/h", 5 to "+5 km/h", 10 to "+10 km/h").forEach { (v, label) ->
                            val sel = s.speedTolerance == v
                            Text(label, color = if (sel) Color.White else NavColors.TextDim, style = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                                    .background(if (sel) NavColors.Electric.copy(alpha = 0.35f) else NavColors.Surface)
                                    .border(1.dp, if (sel) NavColors.Cyan else NavColors.GlassBorder, RoundedCornerShape(12.dp))
                                    .clickable { scope.launch { app.settings.setSpeedTolerance(v) } }.padding(vertical = 10.dp),
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        }
                    }
                    Text("La limite affichée vient des données OpenStreetMap ; elle peut manquer ou être ancienne.",
                        color = NavColors.TextDim, style = MaterialTheme.typography.bodySmall)
                }
            }
            // --- Voix ---
            item {
                Section("Guidage vocal") {
                    ToggleRow("Annonces vocales", s.voiceEnabled) { v -> scope.launch { app.settings.setVoiceEnabled(v) } }
                    ToggleRow("Annoncer la voie à prendre", s.laneVoice, "« Prenez la voie de gauche », quand les voies sont connues.") { v -> scope.launch { app.settings.setLaneVoice(v) } }
                    ToggleRow("Annoncer les longues portions", s.longStretchVoice, "« Restez sur l'A61 pendant 56 km, puis dans 45 minutes… »") { v -> scope.launch { app.settings.setLongStretchVoice(v) } }
                    Text("Débit de la voix : ${"%.1f".format(s.speechRate)}×", color = NavColors.TextDim, style = MaterialTheme.typography.bodyMedium)
                    Slider(
                        value = s.speechRate, onValueChange = { v -> scope.launch { app.settings.setSpeechRate(v) } },
                        valueRange = 0.7f..1.4f, steps = 6,
                        colors = SliderDefaults.colors(thumbColor = NavColors.Cyan, activeTrackColor = NavColors.Electric),
                    )
                    Text("Volume de la voix : ${(s.voiceVolume * 100).toInt()} %", color = NavColors.TextDim, style = MaterialTheme.typography.bodyMedium)
                    Slider(
                        value = s.voiceVolume, onValueChange = { v -> app.voice.volume = v; scope.launch { app.settings.setVoiceVolume(v) } },
                        valueRange = 0.3f..2f,
                        onValueChangeFinished = { app.voice.speak("Volume du guidage.") },
                        colors = SliderDefaults.colors(thumbColor = NavColors.Cyan, activeTrackColor = NavColors.Electric),
                    )
                    Text(
                        "Voix neuronales Piper : réalistes, téléchargées une fois puis utilisées sans Internet.",
                        color = NavColors.TextDim, style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.height(6.dp))
                    VoiceRow(
                        title = "Voix du système Android", subtitle = "Toujours disponible, qualité selon l'appareil",
                        selected = s.voiceId == VoiceCatalog.ANDROID_TTS, installed = true, progress = null,
                        onSelect = { scope.launch { app.settings.setVoice(VoiceCatalog.ANDROID_TTS) } },
                        onDownload = {}, onDelete = null,
                        onTest = { testVoice(app, VoiceCatalog.ANDROID_TTS, s.voiceId, "Bonjour, je suis la voix du système.") },
                    )
                    // Voix françaises installées dans le téléphone (Google, Samsung…), hors ligne
                    var sysVoices by remember { mutableStateOf<List<android.speech.tts.Voice>?>(null) }
                    LaunchedEffect(Unit) { app.voice.androidFrenchVoices { list -> sysVoices = list } }
                    sysVoices?.takeIf { it.isNotEmpty() }?.let { list ->
                        Text("Voix françaises du téléphone (hors ligne)", color = NavColors.TextDim, style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.padding(top = 6.dp))
                        list.forEachIndexed { i, v ->
                            val id = VoiceCatalog.ANDROID_PREFIX + v.name
                            val region = when (v.locale.country) { "FR" -> "France"; "CA" -> "Canada"; "BE" -> "Belgique"; "CH" -> "Suisse"; else -> v.locale.country }
                            VoiceRow(
                                title = "Voix du téléphone ${i + 1}", subtitle = "Français ($region) · ${v.name}",
                                selected = s.voiceId == id, installed = true, progress = null,
                                onSelect = { scope.launch { app.settings.setVoice(id) } },
                                onDownload = {}, onDelete = null,
                                onTest = { testVoice(app, id, s.voiceId, "Dans 300 mètres, au rond-point, prenez la deuxième sortie.") },
                            )
                        }
                        Text("D'autres voix Google : Paramètres Android › Synthèse vocale › Google › Installer les données vocales › Français.",
                            color = NavColors.TextDim, style = MaterialTheme.typography.bodySmall)
                    }
                    Text("Voix neuronales à télécharger (hors ligne). Les 10 voix expressives Supertonic partagent un seul téléchargement de 129 Mo.",
                        color = NavColors.TextDim, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 6.dp))
                    VoiceCatalog.voices.forEach { v ->
                        val installed = v.archive in installedVoices
                        VoiceRow(
                            title = v.displayName, subtitle = "${v.description} · ${v.approxSizeMb} Mo",
                            selected = s.voiceId == v.id, installed = installed, progress = progress[v.archive],
                            onSelect = { scope.launch { app.settings.setVoice(v.id) } },
                            onDownload = {
                                scope.launch {
                                    voiceError = null
                                    app.voiceStore.download(v).onSuccess { app.settings.setVoice(v.id); app.voice.selectVoice(v.id) }
                                        .onFailure { voiceError = "Téléchargement de ${v.displayName} impossible : ${it.message}" }
                                }
                            },
                            onDelete = if (installed) ({ deleteVoice(app, v, s) }) else null,
                            onTest = { testVoice(app, v.id, s.voiceId, "Dans 300 mètres, au rond-point, prenez la deuxième sortie.") },
                        )
                    }
                    voiceError?.let { Text(it, color = NavColors.Danger) }
                    Text("Partager le journal des annonces", color = NavColors.Cyan, fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 4.dp).clickable {
                            val text = "Journal des annonces NavGPS Pro\n" + app.voice.journalText().ifBlank { "(vide)" }
                            runCatching { context.startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND)
                                .setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, text), "Partager le journal des annonces")) }
                        })
                    Text("Si une annonce manque pendant un trajet, partagez ce journal juste après : il indique chaque annonce dite, en attente ou abandonnée, et chaque recalcul.",
                        color = NavColors.TextDim, style = MaterialTheme.typography.bodySmall)
                    Text("Ces voix téléchargées sont aussi utilisables par les autres applications : Paramètres Android › Accessibilité (ou Gestion générale) › Synthèse vocale › Moteur préféré › NavGPS Pro.",
                        color = NavColors.TextDim, style = MaterialTheme.typography.bodySmall)
                }
            }
            // --- Sons des alertes ---
            item {
                Section("Sons des alertes") {
                    Text("30 sons intégrés, un son du téléphone ou votre propre fichier audio.", color = NavColors.TextDim, style = MaterialTheme.typography.bodyMedium)
                    SoundRow("Zones de danger et radars", s.soundDanger) { v -> scope.launch { app.settings.setSoundDanger(v) } }
                    SoundRow("Excès de vitesse", s.soundSpeed) { v -> scope.launch { app.settings.setSoundSpeed(v) } }
                    SoundRow("Perte du signal GPS", s.soundGps) { v -> scope.launch { app.settings.setSoundGps(v) } }
                    SoundRow("Météo défavorable et travaux", s.soundWeather) { v -> scope.launch { app.settings.setSoundWeather(v) } }
                    ToggleRow("Alerte quand le signal GPS est perdu", s.gpsLostAlert, "Bandeau rouge clignotant, son toutes les 30 s pendant le guidage.") { v -> scope.launch { app.settings.setGpsLostAlert(v) } }
                }
            }
            // --- Carte ---
            item {
                Section("Carte") {
                    ToggleRow("Vue inclinée 3D en navigation", s.map3d) { v -> scope.launch { app.settings.setMap3d(v) } }
                    ToggleRow("Bâtiments en relief", s.buildings3d) { v -> scope.launch { app.settings.setBuildings3d(v) } }
                    ToggleRow("Carte sombre (toujours)", s.mapDark) { v -> scope.launch { app.settings.setMapDark(v) } }
                    ToggleRow("Carte sombre automatique la nuit", s.autoDark, "Entre le coucher et le lever du soleil, calculés pour votre position.") { v -> scope.launch { app.settings.setAutoDark(v) } }
                }
            }
            // --- Trafic en temps réel ---
            item {
                Section("Trafic en temps réel") {
                    var key by remember(s.tomtomKey) { mutableStateOf(s.tomtomKey) }
                    var saved by remember { mutableStateOf(false) }
                    Text(
                        "Avec une clé TomTom gratuite, la carte colore les routes selon la circulation (vert fluide, orange ralenti, rouge bouché) " +
                            "et l'application annonce les ralentissements au départ. Le bouton rond « Trafic » sur la carte l'active ou le coupe à tout moment. " +
                            "Seules la clé et les coordonnées du trajet sont envoyées à TomTom, et seulement avec Internet.",
                        color = NavColors.TextDim, style = MaterialTheme.typography.bodyMedium,
                    )
                    Text("Obtenir une clé : developer.tomtom.com › Register (gratuit) › Dashboard › clé « My first API key ».",
                        color = NavColors.Cyan, style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.clickable { runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://developer.tomtom.com/user/register"))) } })
                    OutlinedTextField(
                        value = key, onValueChange = { key = it.trim(); saved = false }, singleLine = true,
                        label = { Text("Clé TomTom") },
                        supportingText = {
                            val n = fr.navgps.app.routing.TrafficCheck.cleanKey(key).length
                            if (n > 0) Text((if (saved) "Enregistrée · " else "") + "$n caractères" + if (n == 32) " ✓" else " (une clé TomTom en a 32)")
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text("Enregistrer la clé", color = NavColors.Orange, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clickable { scope.launch { app.settings.setTomtomKey(key); if (key.isNotBlank()) app.settings.setTrafficOn(true) }; saved = true })
                    var testing by remember { mutableStateOf(false) }
                    var testResult by remember { mutableStateOf<String?>(null) }
                    Text(if (testing) "Test en cours…" else "Tester la clé", color = NavColors.Cyan, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clickable(enabled = !testing) {
                            testing = true; testResult = null
                            scope.launch {
                                testResult = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    fr.navgps.app.routing.TrafficCheck.testKey(key.ifBlank { s.tomtomKey })
                                }
                                testing = false
                            }
                        })
                    testResult?.let { Text(it, color = NavColors.Text, style = MaterialTheme.typography.bodySmall) }
                    ToggleRow("Afficher le trafic sur la carte", s.trafficOn && s.tomtomKey.isNotBlank()) { v -> scope.launch { app.settings.setTrafficOn(v) } }
                    ToggleRow("Travaux sur la carte et annonce vocale", s.roadworksOn,
                        "Panneau jaune et noir sur la carte et « Attention, travaux dans 1 kilomètre ». Seulement quand le trafic est activé.") { v -> scope.launch { app.settings.setRoadworksOn(v) } }
                }
            }
            // --- Météo sur le trajet ---
            item {
                Section("Météo sur le trajet") {
                    Text(
                        "Prévisions à l'heure de passage le long du trajet (Open-Meteo, gratuit, sans compte) dans « Infos du trajet » et le carnet de route : " +
                            "pluie, fortes pluies, brouillard, verglas, orage, neige, vent fort. Seules les positions du trajet sont envoyées, et seulement si cette option est activée.",
                        color = NavColors.TextDim, style = MaterialTheme.typography.bodyMedium,
                    )
                    ToggleRow("Prévisions météo sur le trajet", s.weatherOn) { v -> scope.launch { app.settings.setWeatherOn(v) } }
                    ToggleRow("Annoncer les zones de météo défavorable", s.weatherAlerts && s.weatherOn,
                        "Pendant le guidage, environ 5 minutes avant d'y entrer, avec un signal rouge clignotant.") { v ->
                        scope.launch { app.settings.setWeatherAlerts(v); if (v) app.settings.setWeatherOn(true) }
                    }
                }
            }
            // --- Simulation ---
            item {
                Section("Simulation") {
                    Text("Vitesse de départ de la simulation : ×${s.simFactor.toInt()}", color = NavColors.TextDim, style = MaterialTheme.typography.bodyMedium)
                    Slider(
                        value = s.simFactor, onValueChange = { v -> scope.launch { app.settings.setSimFactor(Math.round(v).toFloat()) } },
                        valueRange = 1f..20f, steps = 18,
                        colors = SliderDefaults.colors(thumbColor = NavColors.Orange, activeTrackColor = NavColors.Orange),
                    )
                }
            }
            // --- Serveur de cartes (facultatif) ---
            item {
                Section("Serveur de cartes (facultatif)") {
                    var url by remember(s.catalogUrl) { mutableStateOf(s.catalogUrl) }
                    var error by remember { mutableStateOf<String?>(null) }
                    var saved by remember { mutableStateOf(false) }
                    Text(
                        "Inutile pour installer une région : choisissez-la dans Cartes hors ligne. Ce champ sert seulement si vous publiez vos paquets de régions sur votre propre serveur web.",
                        color = NavColors.TextDim, style = MaterialTheme.typography.bodyMedium,
                    )
                    OutlinedTextField(
                        value = url, onValueChange = { url = it; error = null; saved = false }, singleLine = true,
                        label = { Text("Adresse du serveur (https://…)") },
                        placeholder = { Text("https://exemple.fr/navgps/") },
                        isError = error != null,
                        supportingText = { error?.let { Text(it) } ?: if (saved) Text("Enregistré.") else null },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row {
                        Text("Enregistrer", color = NavColors.Orange, fontWeight = FontWeight.Bold,
                            modifier = Modifier.clickable {
                                if (CatalogUrl.isValidOrEmpty(url)) {
                                    scope.launch { app.settings.setCatalogUrl(url) }
                                    error = null; saved = true
                                } else error = CatalogUrl.INVALID_MESSAGE
                            }.padding(8.dp))
                        if (url.isNotBlank()) Text("Effacer", color = NavColors.TextDim, fontWeight = FontWeight.Bold,
                            modifier = Modifier.clickable {
                                url = ""; error = null; saved = true
                                scope.launch { app.settings.setCatalogUrl("") }
                            }.padding(8.dp))
                    }
                }
            }
            item {
                Text(
                    "NavGPS Pro ${fr.navgps.app.BuildConfig.VERSION_NAME} · Données © contributeurs OpenStreetMap (ODbL) · Base Adresse Nationale (Licence Ouverte) · MapLibre · Valhalla · sherpa-onnx · Piper",
                    color = NavColors.TextDim, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 24.dp),
                )
            }
        }
    }
}

/** Fait entendre une voix sans changer la voix choisie pour le guidage. */
private fun testVoice(app: NavGpsApp, id: String, selected: String, text: String) {
    app.voice.selectVoice(id)
    app.voice.speak(text, urgent = true)
    if (id != selected) app.voice.selectVoice(selected)
}

private fun deleteVoice(app: NavGpsApp, v: VoiceInfo, s: AppSettings) {
    app.voiceStore.delete(v)
    if (VoiceCatalog.byId(s.voiceId)?.archive == v.archive) app.voice.selectVoice(VoiceCatalog.ANDROID_TTS)
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    GlassPanel(Modifier.fillMaxWidth(), padding = 18.dp, elevation = 8.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title.uppercase(), style = MaterialTheme.typography.labelSmall, color = NavColors.Cyan)
            content()
        }
    }
}

@Composable
private fun ToggleRow(label: String, value: Boolean, hint: String? = null, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label)
            hint?.let { Text(it, color = NavColors.TextDim, style = MaterialTheme.typography.bodySmall) }
        }
        Switch(checked = value, onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = NavColors.Electric))
    }
}

@Composable
private fun CarTile(icon: CarIcon, selected: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.width(96.dp).clip(RoundedCornerShape(20.dp))
            .background(if (selected) NavColors.Electric.copy(alpha = 0.22f) else NavColors.Surface)
            .border(if (selected) 2.dp else 1.dp, if (selected) NavColors.Cyan else NavColors.GlassBorder, RoundedCornerShape(20.dp))
            .clickable(onClick = onClick).padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(painterResource(icon.res), icon.label, Modifier.height(84.dp))
        Spacer(Modifier.height(6.dp))
        Text(icon.label, style = MaterialTheme.typography.bodyMedium, maxLines = 2, color = if (selected) NavColors.Text else NavColors.TextDim)
    }
}

@Composable
private fun VoiceRow(
    title: String, subtitle: String, selected: Boolean, installed: Boolean, progress: Float?,
    onSelect: () -> Unit, onDownload: () -> Unit, onDelete: (() -> Unit)?, onTest: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(if (selected) NavColors.Electric.copy(alpha = 0.18f) else NavColors.Surface.copy(alpha = 0.7f))
            .border(1.dp, if (selected) NavColors.Cyan else Color.Transparent, RoundedCornerShape(16.dp))
            .clickable(enabled = installed, onClick = onSelect).padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(38.dp).clip(CircleShape).background(NavColors.Orange.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.RecordVoiceOver, null, tint = NavColors.Orange)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(subtitle, color = NavColors.TextDim, style = MaterialTheme.typography.bodyMedium)
            }
            when {
                progress != null -> CircularProgressIndicator(Modifier.size(26.dp), color = NavColors.Cyan, strokeWidth = 3.dp)
                !installed -> IconButton(onClick = onDownload) { Icon(Icons.Filled.Download, "Télécharger", tint = NavColors.Cyan) }
                else -> {
                    IconButton(onClick = onTest) { Icon(Icons.AutoMirrored.Filled.VolumeUp, "Écouter", tint = NavColors.Sky) }
                    if (selected) Icon(Icons.Filled.CheckCircle, "Sélectionnée", tint = NavColors.Success)
                    onDelete?.let { IconButton(onClick = it) { Icon(Icons.Filled.Delete, "Supprimer", tint = NavColors.TextDim) } }
                }
            }
        }
        progress?.let {
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth(), color = NavColors.Cyan, trackColor = NavColors.SurfaceHigh)
        }
    }
}

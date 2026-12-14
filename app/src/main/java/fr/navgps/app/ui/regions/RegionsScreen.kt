package fr.navgps.app.ui.regions

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import fr.navgps.app.NavGpsApp
import fr.navgps.app.data.AppSettings
import fr.navgps.app.data.DownloadState
import fr.navgps.app.data.RegionInfo
import fr.navgps.app.ui.components.AppBackground
import fr.navgps.app.ui.components.GlassPanel
import fr.navgps.app.ui.map.GradientButton
import fr.navgps.app.ui.theme.NavColors
import kotlinx.coroutines.launch

@Composable
fun RegionsScreen(onBack: () -> Unit) {
    val app = LocalContext.current.applicationContext as NavGpsApp
    val scope = rememberCoroutineScope()
    val settings by app.settings.settings.collectAsState(initial = AppSettings())
    val installed by app.regions.installed.collectAsState()
    val downloads by app.regions.downloads.collectAsState()
    var catalog by remember { mutableStateOf<List<RegionInfo>>(emptyList()) }
    var catalogError by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var confirmFor by remember { mutableStateOf<RegionInfo?>(null) }

    fun loadCatalog() {
        if (settings.catalogUrl.isBlank()) { catalogError = null; return }
        loading = true
        scope.launch {
            app.regions.fetchCatalog(settings.catalogUrl)
                .onSuccess { catalog = it.regions; catalogError = null }
                .onFailure { catalogError = it.message }
            loading = false
        }
    }
    LaunchedEffect(settings.catalogUrl) { loadCatalog() }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            app.regions.importZip(uri).onSuccess { info ->
                android.widget.Toast.makeText(app, "${info.name} est installée.", android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }

    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    fun startBuild(r: RegionInfo) {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            androidx.core.content.ContextCompat.checkSelfPermission(app, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) notifPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        app.regionBuilds.start(r)
    }
    val updStatus by app.mapUpdates.status.collectAsState()
    val checking by app.mapUpdates.checking.collectAsState()
    val night by app.mapUpdates.night.collectAsState()
    var updateFor by remember { mutableStateOf<List<fr.navgps.app.data.InstalledRegion>?>(null) }
    var keepOsm by remember { mutableStateOf(app.mapUpdates.keepOsm) }
    // Régions toutes prêtes sur GitHub (index chargé une fois)
    val ready by produceState<Map<String, fr.navgps.app.data.RegionPackEntry>>(emptyMap()) {
        value = runCatching { app.regionPacks.index().regions.filterValues { it.complete } }.getOrDefault(emptyMap())
    }
    // Vérification automatique, au plus une fois par jour (une petite requête par extrait OpenStreetMap)
    LaunchedEffect(installed.size) {
        if (installed.isNotEmpty() && System.currentTimeMillis() - app.mapUpdates.lastCheck > 86_400_000L) runCatching { app.mapUpdates.check() }
    }
    fun infoOf(r: fr.navgps.app.data.InstalledRegion): RegionInfo {
        val spec = app.regions.builtin.firstOrNull { it.id == r.info.id }
        return if (r.info.sources.isEmpty() && spec != null) r.info.copy(sources = spec.sources, ban = spec.ban, pbfMb = spec.pbfMb) else r.info
    }
    updateFor?.let { list ->
        UpdateDialog(
            regions = list, status = updStatus, kept = { app.mapUpdates.hasKeptData(it) || it.info.id in ready }, pbfMb = { infoOf(it).pbfMb },
            ready = list.all { it.info.id in ready },
            onDismiss = { updateFor = null },
            onNow = { roads, map ->
                if (android.os.Build.VERSION.SDK_INT >= 33 &&
                    androidx.core.content.ContextCompat.checkSelfPermission(app, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
                ) notifPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                list.forEach { app.mapUpdates.cancelNight(it.info.id); app.regionBuilds.startUpdate(infoOf(it), fr.navgps.app.regionbuild.RegionBuilder.UpdateOptions(roads, map)) }
                updateFor = null
            },
            onNight = { roads, map ->
                if (android.os.Build.VERSION.SDK_INT >= 33 &&
                    androidx.core.content.ContextCompat.checkSelfPermission(app, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
                ) notifPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                app.mapUpdates.scheduleNight(list.map { fr.navgps.app.data.MapUpdates.NightRequest(it.info.id, roads, map) })
                android.widget.Toast.makeText(app, "Mise à jour prévue cette nuit à partir de 2 h, si le téléphone est en charge et en Wi-Fi.", android.widget.Toast.LENGTH_LONG).show()
                updateFor = null
            },
        )
    }

    confirmFor?.let { r ->
        val pack = ready[r.id]
        val e = remember(r.id, pack) { app.regionBuilder.estimate(r, pack) }
        val resume = app.regionBuilder.hasPartialWork(r.id)
        val notEnoughSpace = e.freeMb < e.peakMb
        AlertDialog(
            onDismissRequest = { confirmFor = null },
            containerColor = NavColors.Navy,
            title = { Text(if (resume) "Reprendre ${r.name}" else "Télécharger ${r.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("• Téléchargement : environ ${formatSize(e.downloadMb)}. Le Wi-Fi est conseillé.", color = NavColors.Text)
                    Text("• Place utilisée une fois installée : environ ${formatSize(e.installedMb)}. Pendant l'installation : jusqu'à ${formatSize(e.peakMb)} (libre : ${formatSize(e.freeMb.toInt())}).",
                        color = if (notEnoughSpace) NavColors.Danger else NavColors.Text)
                    if (pack != null) Text("• Carte toute prête (données OpenStreetMap du ${frDate(pack.osmDate)}) : le téléphone ne fait que la télécharger, rien à préparer.", color = NavColors.Text)
                    else Text("• Le réseau routier (Valhalla) arrive tout prêt depuis GitHub ; le téléphone prépare ensuite l'index des adresses et des lieux : comptez de 10 à 40 minutes selon la région et le téléphone. Branchez-le sur le secteur.", color = NavColors.Text)
                    Text("• Vous pouvez quitter l'application : le travail continue en arrière-plan. En cas de coupure, il reprend là où il s'était arrêté.", color = NavColors.TextDim)
                    if (notEnoughSpace) Text("Espace de stockage insuffisant : libérez de la place avant de continuer.", color = NavColors.Danger)
                }
            },
            confirmButton = {
                TextButton(enabled = !notEnoughSpace, onClick = { confirmFor = null; startBuild(r) }) {
                    Text(if (resume) "Reprendre" else "Télécharger", color = if (notEnoughSpace) NavColors.TextDim else NavColors.Orange)
                }
            },
            dismissButton = {
                Row {
                    if (resume) TextButton(onClick = { app.regionBuilder.discard(r.id); confirmFor = null }) { Text("Effacer l'essai", color = NavColors.TextDim) }
                    TextButton(onClick = { confirmFor = null }) { Text("Annuler", color = NavColors.Sky) }
                }
            },
        )
    }

    AppBackground(dim = 0.85f) {
        LazyColumn(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Retour", tint = NavColors.Cyan) }
                    Text("Cartes hors ligne", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                    if (settings.catalogUrl.isNotBlank()) IconButton(onClick = ::loadCatalog) { Icon(Icons.Filled.Refresh, "Actualiser", tint = NavColors.Sky) }
                }
                Text(
                    "Chaque région contient la carte, les itinéraires voiture et piéton, les adresses et les lieux. Internet n'est nécessaire que pour le téléchargement et les mises à jour.",
                    color = NavColors.TextDim, style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (installed.isNotEmpty()) item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Mises à jour", style = MaterialTheme.typography.titleMedium)
                        val behind = installed.count { (updStatus[it.info.id]?.behindDays ?: 0) > 0 }
                        Text(
                            when {
                                checking -> "Vérification…"
                                night.isNotEmpty() -> "Prévue cette nuit pour ${night.size} carte${if (night.size > 1) "s" else ""} (en charge et en Wi-Fi)"
                                app.mapUpdates.lastCheck == 0L -> "Pas encore vérifiées"
                                behind == 0 -> "Toutes les cartes sont à jour"
                                else -> "$behind carte${if (behind > 1) "s" else ""} à mettre à jour"
                            },
                            color = NavColors.TextDim, style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    TextButton(enabled = !checking, onClick = { scope.launch { runCatching { app.mapUpdates.check() } } }) {
                        Text("Vérifier", color = NavColors.Cyan)
                    }
                    val toUpdate = installed.filter { (updStatus[it.info.id]?.behindDays ?: 0) > 0 || (app.mapUpdates.ageDays(it) ?: 0) > fr.navgps.app.data.MapUpdates.OLD_DAYS }
                    if (toUpdate.isNotEmpty()) TextButton(onClick = { updateFor = toUpdate }) { Text("Tout mettre à jour", color = NavColors.Orange) }
                    if (night.isNotEmpty()) TextButton(onClick = { app.mapUpdates.cancelNight() }) { Text("Annuler la nuit", color = NavColors.TextDim) }
                }
            }
            item { NavGpsImportCard(app) }
            if (installed.isNotEmpty()) item { RoutingCard(app, installed) }
            downloads["import"]?.let { st -> item { StateLine("Import du fichier", st) { app.regions.clearState("import") } } }

            item { Label("Installées") }
            if (installed.isEmpty()) item { Text("Aucune région pour l'instant.", color = NavColors.TextDim) }
            items(installed, key = { "i-" + it.info.id }) { r ->
                val remote = catalog.firstOrNull { it.id == r.info.id }
                val update = remote != null && app.regions.hasUpdate(remote)
                val spec = app.regions.builtin.firstOrNull { it.id == r.info.id }
                val jVersion = remember(r.info.id, downloads[r.info.id]) { fr.navgps.app.routing.JunctionDb.versionOf(r.junctionsDb) }
                val sVersion = remember(r.info.id, downloads[r.info.id]) { fr.navgps.app.search.SearchRepository.versionOf(r.searchDb) }
                val missingJ = spec != null && downloads[r.info.id] !is DownloadState.Running &&
                    (jVersion < fr.navgps.app.routing.JunctionDb.VERSION || !r.terrain.exists() || sVersion < fr.navgps.app.regionbuild.SearchIndexBuild.VERSION)
                val st = updStatus[r.info.id]
                val age = app.mapUpdates.ageDays(r)
                val running = downloads[r.info.id] is DownloadState.Running
                val nightPlanned = night.any { it.id == r.info.id }
                val updLine = when {
                    running -> null
                    nightPlanned -> "Mise à jour prévue cette nuit"
                    st?.error != null -> null
                    st?.behindDays == 0 -> "À jour"
                    st?.behindDays != null -> "${st.behindDays} jour${if (st.behindDays > 1) "s" else ""} de modifications OpenStreetMap" +
                        if (st.quick) " (mise à jour rapide)" else ""
                    age != null && age > fr.navgps.app.data.MapUpdates.OLD_DAYS -> "Données de plus de 3 mois : mise à jour conseillée"
                    else -> null
                }
                RegionCard(
                    name = r.info.name,
                    detail = "Données du ${frDate(r.info.date)} · ${r.sizeBytes / 1_000_000} Mo" + (updLine?.let { "\n$it" } ?: ""),
                    state = downloads[r.info.id],
                    actions = {
                        if (update) IconButton(onClick = { scope.launch { app.regions.download(remote!!) } }) {
                            Icon(Icons.Filled.SystemUpdate, "Mettre à jour", tint = NavColors.Orange)
                        }
                        if (!update && spec != null && downloads[r.info.id] !is DownloadState.Running) IconButton(onClick = { updateFor = listOf(r) }) {
                            Icon(Icons.Filled.Refresh, "Mettre à jour avec les données du jour", tint = if ((st?.behindDays ?: 0) > 0) NavColors.Orange else NavColors.Sky)
                        }
                        if (downloads[r.info.id] is DownloadState.Running) IconButton(onClick = { app.regionBuilds.cancel(r.info.id) }) {
                            Icon(Icons.Filled.Close, "Arrêter", tint = NavColors.TextDim)
                        } else IconButton(onClick = { app.regions.delete(r.info.id) }) { Icon(Icons.Filled.Delete, "Supprimer", tint = NavColors.TextDim) }
                    },
                    badge = when {
                        update -> "Mise à jour disponible"
                        !running && !app.routingTiles.hasRouting(r.info.id) -> "Itinéraires : réseau routier pas encore installé (voir « Réseau routier » plus haut)."
                        missingJ -> "Nouveau : GPL et bornes de recharge, lieux, relief, péages, voies, radars. Touchez pour compléter."
                        else -> null
                    },
                    onDismissError = { app.regions.clearState(r.info.id) },
                    onClick = if (spec != null && !running) ({ updateFor = listOf(r) }) else null,
                )
            }

            item { Label("Ajouter une région") }
            item {
                Text(
                    "Touchez une région pour la télécharger. Le téléphone récupère les données libres (OpenStreetMap, Base Adresse Nationale), la carte et le réseau routier tout prêt, puis prépare lui-même la recherche.",
                    color = NavColors.TextDim, style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (settings.catalogUrl.isNotBlank()) {
                when {
                    loading -> item { LinearProgressIndicator(Modifier.fillMaxWidth(), color = NavColors.Cyan) }
                    catalogError != null -> item {
                        Text("Serveur de cartes injoignable : ${catalogError!!}", color = NavColors.Danger, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            item {
                OutlinedTextField(
                    value = query, onValueChange = { query = it }, singleLine = true,
                    leadingIcon = { Icon(Icons.Filled.Search, null, tint = NavColors.Sky) },
                    placeholder = { Text("Rechercher une région ou une ville") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            val remoteById = catalog.associateBy { it.id }
            val all = app.regions.builtin.map { b -> remoteById[b.id]?.let { r -> r.copy(group = b.group.ifBlank { r.group }, description = r.description.ifBlank { b.description }) } ?: b } +
                catalog.filter { r -> app.regions.builtin.none { it.id == r.id } }
            val q = query.trim().lowercase()
            val available = all.filter { c -> installed.none { it.info.id == c.id } }
                .filter { q.isEmpty() || it.name.lowercase().contains(q) || it.description.lowercase().contains(q) || it.id.contains(q) }
            if (available.isEmpty()) item { Text("Aucune région ne correspond.", color = NavColors.TextDim) }
            available.groupBy { it.group.ifBlank { "Autres" } }.forEach { (group, regions) ->
                item(key = "g-$group") { Label(group) }
                items(regions, key = { "c-" + it.id }) { r ->
                    val remote = remoteById[r.id]
                    val st = downloads[r.id]
                    val running = st is DownloadState.Running
                    val action = {
                        when {
                            running -> {}
                            remote != null -> { scope.launch { app.regions.download(remote) }; Unit }
                            r.sources.isNotEmpty() -> confirmFor = r
                            else -> {}
                        }
                    }
                    val partial = !running && app.regionBuilder.hasPartialWork(r.id)
                    RegionCard(
                        name = r.name,
                        detail = listOfNotNull(
                            if (r.sizeMb > 0) (if (remote != null) "${r.sizeMb} Mo" else "≈ ${formatSize(r.sizeMb)}") else null,
                            r.description.ifBlank { null },
                            if (remote != null) r.date.ifBlank { null } else null,
                        ).joinToString(" · "),
                        badge = if (partial) "Préparation interrompue : touchez pour reprendre" else null,
                        state = st,
                        onClick = action,
                        actions = {
                            if (running) IconButton(onClick = { app.regionBuilds.cancel(r.id) }) {
                                Icon(Icons.Filled.Close, "Arrêter", tint = NavColors.TextDim)
                            } else IconButton(onClick = action) {
                                Icon(Icons.Filled.CloudDownload, "Télécharger", tint = NavColors.Cyan)
                            }
                        },
                        onDismissError = { app.regions.clearState(r.id) },
                    )
                }
            }
            if (installed.isNotEmpty()) item {
                val keptMb = installed.sumOf { app.mapUpdates.keptMb(it) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Mises à jour rapides", style = MaterialTheme.typography.titleSmall)
                        Text("Garde les données OpenStreetMap de chaque carte (environ la taille de son téléchargement" +
                            (if (keptMb > 0) ", ${formatSize(keptMb.toInt())} aujourd'hui" else "") +
                            ") : une mise à jour ne télécharge plus que les modifications du jour, quelques Mo.",
                            color = NavColors.TextDim, style = MaterialTheme.typography.bodySmall)
                    }
                    androidx.compose.material3.Switch(checked = keepOsm, onCheckedChange = {
                        keepOsm = it; app.mapUpdates.keepOsm = it
                        if (!it) installed.forEach { r -> java.io.File(r.dir, "osm").deleteRecursively() }
                    })
                }
            }
            item {
                Spacer(Modifier.height(4.dp))
                GradientButton(
                    "Installer un paquet .zip déjà sur le téléphone", Icons.Filled.FolderOpen, warm = true,
                    onClick = { importer.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

private fun frDate(iso: String): String =
    iso.take(10).split('-').takeIf { it.size == 3 }?.let { "${it[2]}/${it[1]}/${it[0]}" } ?: iso.ifBlank { "?" }

/** Mise à jour d'une ou plusieurs cartes : légère ou avec le réseau routier, fond de carte en option, maintenant ou la nuit. */
@Composable
private fun UpdateDialog(
    regions: List<fr.navgps.app.data.InstalledRegion>,
    status: Map<String, fr.navgps.app.data.MapUpdates.Status>,
    kept: (fr.navgps.app.data.InstalledRegion) -> Boolean,
    pbfMb: (fr.navgps.app.data.InstalledRegion) -> Int,
    ready: Boolean = false,
    onDismiss: () -> Unit,
    onNow: (roads: Boolean, map: Boolean) -> Unit,
    onNight: (roads: Boolean, map: Boolean) -> Unit,
) {
    var roads by remember { mutableStateOf(false) }
    var map by remember { mutableStateOf(false) }
    val notKept = regions.filter { !kept(it) || status[it.info.id]?.quick == false }
    val firstMb = notKept.sumOf { pbfMb(it) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = NavColors.Navy,
        title = { Text(if (regions.size == 1) "Mettre à jour ${regions[0].info.name}" else "Mettre à jour ${regions.size} cartes") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.scrollableColumn()) {
                Text(if (ready) "Lieux et adresses, voies et panneaux, radars, stations (GPL, recharge), aires et péages : dernière version préparée chaque semaine sur GitHub, simplement téléchargée."
                    else "Toujours refaits, en quelques minutes : lieux et adresses, voies et panneaux, radars, stations (GPL, recharge), aires et péages.",
                    color = NavColors.Text, style = MaterialTheme.typography.bodyMedium)
                Choice(roads, { roads = it }, "Réseau routier aussi",
                    "Dernière version préparée chaque semaine sur GitHub : nouvelles routes, sens interdits, limitations. Toutes vos cartes passent ensemble à la nouvelle version (téléchargement de leur réseau routier).")
                Choice(map, { map = it }, "Fond de carte aussi",
                    "Affichage des nouvelles routes et bâtiments : retéléchargement de la carte (le plus long). Rarement utile.")
                if (notKept.isNotEmpty()) Text(
                    "Première mise à jour" + (if (regions.size > 1) " de ${notKept.size} carte${if (notKept.size > 1) "s" else ""}" else "") +
                        " : le téléphone retélécharge les données OpenStreetMap (environ ${formatSize(firstMb)}). Ensuite, il ne télécharge plus que les modifications du jour.",
                    color = NavColors.Orange, style = MaterialTheme.typography.bodySmall)
                else Text(if (ready) "Seuls les fichiers republiés depuis votre installation sont téléchargés." else "Seules les modifications publiées depuis la dernière mise à jour sont téléchargées (quelques Mo).",
                    color = NavColors.TextDim, style = MaterialTheme.typography.bodySmall)
                Text("« Cette nuit » : à partir de 2 h, si le téléphone est branché et en Wi-Fi ; une carte après l'autre.",
                    color = NavColors.TextDim, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            Row {
                TextButton(onClick = { onNight(roads, map) }) { Text("Cette nuit", color = NavColors.Cyan) }
                TextButton(onClick = { onNow(roads, map) }) { Text("Maintenant", color = NavColors.Orange) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler", color = NavColors.TextDim) } },
    )
}

@Composable
private fun Modifier.scrollableColumn(): Modifier = this.then(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()))

@Composable
private fun Choice(checked: Boolean, onChange: (Boolean) -> Unit, title: String, detail: String) {
    Row(verticalAlignment = Alignment.Top, modifier = Modifier.clickable { onChange(!checked) }) {
        androidx.compose.material3.Checkbox(checked = checked, onCheckedChange = onChange)
        Column(Modifier.padding(top = 12.dp)) {
            Text(title, color = NavColors.Text, style = MaterialTheme.typography.titleSmall)
            Text(detail, color = NavColors.TextDim, style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun formatSize(mb: Int): String =
    if (mb >= 1000) String.format(java.util.Locale.FRENCH, "%.1f Go", mb / 1000.0) else "$mb Mo"

@Composable
private fun Label(t: String) = Text(t.uppercase(), style = MaterialTheme.typography.labelSmall, color = NavColors.Cyan)

@Composable
private fun RegionCard(
    name: String, detail: String, state: DownloadState?, actions: @Composable () -> Unit,
    badge: String? = null, badgeColor: androidx.compose.ui.graphics.Color = NavColors.Orange, onDismissError: () -> Unit, onClick: (() -> Unit)? = null,
) {
    GlassPanel(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(24.dp)).clickable(onClick = onClick) else Modifier), padding = 14.dp, elevation = 8.dp) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(42.dp).clip(CircleShape).background(NavColors.Electric.copy(alpha = 0.2f)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Map, null, tint = NavColors.Cyan)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(name, style = MaterialTheme.typography.titleMedium)
                    Text(detail, color = NavColors.TextDim, style = MaterialTheme.typography.bodyMedium)
                    badge?.let { Text(it, color = badgeColor, style = MaterialTheme.typography.labelLarge) }
                }
                actions()
            }
            state?.let { StateLine(null, it, onDismissError) }
        }
    }
}

@Composable
private fun StateLine(title: String?, st: DownloadState, onDismiss: () -> Unit) {
    Column(Modifier.padding(top = 8.dp)) {
        when (st) {
            is DownloadState.Running -> {
                Text("${title ?: st.phase} · ${(st.progress * 100).toInt()} %", color = NavColors.Sky, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(progress = { st.progress }, modifier = Modifier.fillMaxWidth(), color = NavColors.Cyan, trackColor = NavColors.SurfaceHigh)
            }
            is DownloadState.Failed -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text(st.message, color = NavColors.Danger, modifier = Modifier.weight(1f))
                IconButton(onClick = onDismiss) { Icon(Icons.Filled.Delete, "Fermer", tint = NavColors.TextDim) }
            }
        }
    }
}


/** Réseau routier Valhalla : version installée, vérification et mise à jour (tuiles préparées chaque semaine sur GitHub). */
@Composable
private fun RoutingCard(app: fr.navgps.app.NavGpsApp, installed: List<fr.navgps.app.data.InstalledRegion>) {
    val st by app.routingTiles.state.collectAsState()
    val busy by app.routingTiles.busy.collectAsState()
    val msg by app.routingTiles.message.collectAsState()
    var latest by remember { mutableStateOf<fr.navgps.app.data.TilesManifest?>(null) }
    val missing = installed.filter { st.packs[it.info.id] == null }
    val outdated = latest?.let { app.routingTiles.outdated(it) }.orEmpty()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Réseau routier (Valhalla)", style = MaterialTheme.typography.titleMedium)
                val ver = st.datasets.values.mapNotNull { d -> d.osmDate.takeIf { it.isNotBlank() } }.minOrNull()
                Text(
                    when {
                        busy != null -> "${busy!!.first} ${(busy!!.second * 100).toInt()} %"
                        st.datasets.isEmpty() -> "Pas encore installé"
                        outdated.isNotEmpty() -> "Nouvelle version disponible"
                        ver != null -> "Données du ${frDate(ver)}" + if (missing.isNotEmpty()) " · ${missing.size} carte${if (missing.size > 1) "s" else ""} sans itinéraires" else ""
                        else -> "Installé"
                    },
                    color = NavColors.TextDim, style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (busy == null) {
                TextButton(onClick = {
                    app.routingTiles.launch(app.appScope) { _ ->
                        val m = app.routingTiles.fetchManifest(); latest = m
                        val o = app.routingTiles.outdated(m)
                        if (o.isEmpty()) "Le réseau routier est à jour (publié le ${frDate(m.built.take(10))})." else "Une nouvelle version est disponible : touchez « Mettre à jour »."
                    }
                }) { Text("Vérifier", color = NavColors.Cyan) }
                if (missing.isNotEmpty() || outdated.isNotEmpty()) TextButton(onClick = {
                    app.routingTiles.launch(app.appScope) { p ->
                        val done = app.routingTiles.updateAll(p)
                        val miss = installed.filter { !app.routingTiles.hasRouting(it.info.id) }
                        val failed = ArrayList<String>()
                        for ((i, r) in miss.withIndex()) runCatching {
                            app.routingTiles.installRegion(r.info.id) { l, f -> p.update("$l (${r.info.name})", (i + f) / miss.size) }
                        }.onFailure { failed += "${r.info.name} : ${it.message}" }
                        latest = null
                        if (failed.isNotEmpty()) failed.joinToString("\n")
                        else if (done.isEmpty() && miss.isEmpty()) "Rien à mettre à jour." else "Réseau routier installé et à jour."
                    }
                }) { Text("Mettre à jour", color = NavColors.Orange) }
            }
        }
        msg?.let { Text(it, color = NavColors.Sky, style = MaterialTheme.typography.bodySmall) }
    }
}


/** Cartes déjà présentes dans NavGPS (version GraphHopper) : reprise sans nouveau téléchargement. */
@Composable
private fun NavGpsImportCard(app: fr.navgps.app.NavGpsApp) {
    val imp = app.navgpsImport
    val list by imp.available.collectAsState()
    val busy by imp.busy.collectAsState()
    val msg by imp.message.collectAsState()
    val installedNow by app.regions.installed.collectAsState()
    LaunchedEffect(installedNow.size) { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { imp.refresh() } }
    var ask by remember { mutableStateOf(false) }
    val regions = list.orEmpty()
    if (regions.isEmpty() && busy == null && msg == null) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Cartes de NavGPS", style = MaterialTheme.typography.titleMedium)
        when {
            busy != null -> {
                Text(busy!!.first, color = NavColors.TextDim, style = MaterialTheme.typography.bodyMedium)
                LinearProgressIndicator(progress = { busy!!.second }, modifier = Modifier.fillMaxWidth(), color = NavColors.Cyan)
            }
            regions.isNotEmpty() -> {
                val mb = regions.sumOf { it.bytes } / 1_000_000
                Text("NavGPS a déjà ${regions.size} carte${if (regions.size > 1) "s" else ""} sur ce téléphone (${regions.joinToString(", ") { it.info.name }}, ${formatSize(mb.toInt())}). " +
                    "NavGPS Pro peut les reprendre sans les retélécharger ; seul le réseau routier Valhalla sera téléchargé.",
                    color = NavColors.TextDim, style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { ask = true }) { Text("Reprendre les cartes de NavGPS", color = NavColors.Orange) }
            }
        }
        msg?.let { Text(it, color = NavColors.Sky, style = MaterialTheme.typography.bodySmall) }
    }
    if (ask) {
        val free = remember { imp.freeBytes() / 1_000_000 }
        val biggest = regions.maxOfOrNull { it.bytes / 1_000_000 } ?: 0
        val total = regions.sumOf { it.bytes } / 1_000_000
        AlertDialog(
            onDismissRequest = { ask = false },
            containerColor = NavColors.Navy,
            title = { Text("Reprendre ${regions.size} carte${if (regions.size > 1) "s" else ""} de NavGPS") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.scrollableColumn()) {
                    Text("• Déplacer : chaque carte passe dans NavGPS Pro et est aussitôt retirée de NavGPS. Rien n'est en double ; il suffit d'environ ${formatSize(biggest.toInt() + 200)} libres (libre : ${formatSize(free.toInt())}). NavGPS n'aura plus ces cartes.", color = NavColors.Text)
                    Text("• Copier : NavGPS garde aussi ses cartes, en secours. Il faut environ ${formatSize(total.toInt() + 200)} libres en plus.", color = NavColors.Text)
                    Text("Le réseau routier Valhalla de chaque carte est ensuite téléchargé (quelques centaines de Mo par région). Wi-Fi conseillé. Gardez NavGPS Pro ouvert pendant la reprise.", color = NavColors.TextDim)
                }
            },
            confirmButton = {
                TextButton(onClick = { ask = false; imp.start(app.appScope, regions.map { it.info.id }, move = true) }) { Text("Déplacer", color = NavColors.Orange) }
            },
            dismissButton = {
                Row {
                    TextButton(enabled = free > total + 200, onClick = { ask = false; imp.start(app.appScope, regions.map { it.info.id }, move = false) }) {
                        Text("Copier", color = if (free > total + 200) NavColors.Cyan else NavColors.TextDim)
                    }
                    TextButton(onClick = { ask = false }) { Text("Annuler", color = NavColors.Sky) }
                }
            },
        )
    }
}

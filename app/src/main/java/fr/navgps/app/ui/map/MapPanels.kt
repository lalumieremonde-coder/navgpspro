package fr.navgps.app.ui.map

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Traffic
import androidx.compose.material.icons.filled.GpsOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material.icons.filled.Business
import androidx.compose.material.icons.filled.TheaterComedy
import androidx.compose.material.icons.filled.SportsSoccer
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.DirectionsBike
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.EvStation
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Hotel
import androidx.compose.material.icons.filled.LocalCafe
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.LocalHospital
import androidx.compose.material.icons.filled.LocalParking
import androidx.compose.material.icons.filled.LocationCity
import androidx.compose.material.icons.filled.Museum
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Park
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShoppingBag
import androidx.compose.material.icons.filled.Signpost
import androidx.compose.material.icons.filled.Slideshow
import androidx.compose.material.icons.filled.Train
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.TripOrigin
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Info
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.navgps.app.navigation.Format
import fr.navgps.app.routing.TravelMode
import fr.navgps.app.search.Place
import fr.navgps.app.search.PlaceKind
import fr.navgps.app.search.PoiCategory
import fr.navgps.app.ui.components.AppBackground
import fr.navgps.app.ui.components.GlassPanel
import fr.navgps.app.ui.theme.NavColors

// ---------------- Barre de recherche ----------------

@Composable
fun SearchPill(onClick: () -> Unit, onSettings: () -> Unit, onRides: () -> Unit = {}) {
    GlassPanel(Modifier.fillMaxWidth().clickable(onClick = onClick), shape = RoundedCornerShape(28.dp), padding = 6.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(NavColors.accentGradient),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.Search, null, tint = Color.White) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Où allons-nous ?", style = MaterialTheme.typography.titleMedium, color = NavColors.Text)
                Text("Adresse, lieu, ville…", style = MaterialTheme.typography.bodyMedium, color = NavColors.TextDim)
            }
            IconButton(onClick = onRides) { Icon(Icons.AutoMirrored.Filled.DirectionsBike, "Mes sorties à vélo", tint = NavColors.Success) }
            IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, "Réglages", tint = NavColors.Sky) }
        }
    }
}

fun PoiCategory.icon(): ImageVector = when (this) {
    PoiCategory.RESTAURANT -> Icons.Filled.Restaurant
    PoiCategory.CAFE -> Icons.Filled.LocalCafe
    PoiCategory.MUSEUM -> Icons.Filled.Museum
    PoiCategory.MONUMENT -> Icons.Filled.AccountBalance
    PoiCategory.FUEL -> Icons.Filled.LocalGasStation
    PoiCategory.CHARGING -> Icons.Filled.EvStation
    PoiCategory.PARKING -> Icons.Filled.LocalParking
    PoiCategory.HOTEL -> Icons.Filled.Hotel
    PoiCategory.SHOP -> Icons.Filled.ShoppingBag
    PoiCategory.HEALTH -> Icons.Filled.LocalHospital
    PoiCategory.PARK -> Icons.Filled.Park
    PoiCategory.TRANSPORT -> Icons.Filled.Train
    PoiCategory.PUBLIC -> Icons.Filled.AccountBalance
    PoiCategory.EDUCATION -> Icons.Filled.School
    PoiCategory.BUSINESS -> Icons.Filled.Business
    PoiCategory.CULTURE -> Icons.Filled.TheaterComedy
    PoiCategory.SPORT -> Icons.Filled.SportsSoccer
    PoiCategory.OTHER -> Icons.Filled.Place
}

fun PoiCategory.color(): Color = when (this) {
    PoiCategory.RESTAURANT, PoiCategory.CAFE -> NavColors.Orange
    PoiCategory.MUSEUM, PoiCategory.MONUMENT -> Color(0xFFC084FC)
    PoiCategory.FUEL, PoiCategory.CHARGING, PoiCategory.PARKING -> NavColors.Sky
    PoiCategory.HOTEL -> Color(0xFFF472B6)
    PoiCategory.HEALTH -> Color(0xFFF87171)
    PoiCategory.PARK -> NavColors.Success
    PoiCategory.TRANSPORT -> Color(0xFFA3E635)
    PoiCategory.PUBLIC -> Color(0xFF60A5FA)
    PoiCategory.EDUCATION -> Color(0xFFFBBF24)
    PoiCategory.BUSINESS -> Color(0xFF94A3B8)
    PoiCategory.CULTURE -> Color(0xFFE879F9)
    PoiCategory.SPORT -> Color(0xFF34D399)
    else -> NavColors.TextDim
}

private val quickCategories = listOf(
    PoiCategory.RESTAURANT, PoiCategory.FUEL, PoiCategory.PUBLIC, PoiCategory.SHOP, PoiCategory.HEALTH, PoiCategory.MUSEUM,
    PoiCategory.MONUMENT, PoiCategory.EDUCATION, PoiCategory.BUSINESS, PoiCategory.PARKING, PoiCategory.CHARGING,
    PoiCategory.HOTEL, PoiCategory.CAFE, PoiCategory.CULTURE, PoiCategory.SPORT, PoiCategory.PARK, PoiCategory.TRANSPORT,
)

@Composable
fun CategoryChips(onPick: (PoiCategory) -> Unit, selected: PoiCategory? = null) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(horizontal = 2.dp)) {
        items(quickCategories) { cat ->
            val active = cat == selected
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (active) cat.color().copy(alpha = 0.3f) else NavColors.Glass)
                    .border(1.dp, if (active) cat.color() else NavColors.GlassBorder, RoundedCornerShape(50))
                    .clickable { onPick(cat) }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(cat.icon(), null, tint = cat.color(), modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(cat.label, style = MaterialTheme.typography.labelLarge, color = NavColors.Text)
            }
        }
    }
}

// ---------------- Panneau de recherche ----------------

@Composable
fun SearchPanel(
    query: String,
    results: List<Place>,
    nearbyCategory: PoiCategory?,
    onQuery: (String) -> Unit,
    onPick: (Place) -> Unit,
    onBack: () -> Unit,
    onCategory: (PoiCategory) -> Unit,
    pickingOrigin: Boolean = false,
    pickingStop: Boolean = false,
    onMyPosition: () -> Unit = {},
    places: fr.navgps.app.data.PlacesData = fr.navgps.app.data.PlacesData(),
    historyMatches: List<fr.navgps.app.data.SavedPlace> = emptyList(),
    onPickHistory: (fr.navgps.app.data.SavedPlace) -> Unit = {},
    onRemoveHistory: (fr.navgps.app.data.SavedPlace) -> Unit = {},
    onPickFavorite: (fr.navgps.app.data.Favorite) -> Unit = {},
    onManagePlaces: () -> Unit = {},
    onlineResults: List<Place> = emptyList(),
    onlineSearching: Boolean = false,
    onlineMessage: String? = null,
    onSearchOnline: () -> Unit = {},
    onOpenTrips: (() -> Unit)? = null,
) {
    var favCategory by remember { mutableStateOf<String?>(null) }
    val idle = fr.navgps.app.search.AddressQuery.isBlankQuery(query) && nearbyCategory == null
    // Recherche détaillée : rue, ville et pays dans des champs séparés
    val addr = fr.navgps.app.search.AddressQuery.decode(query)
    var detailed by remember { mutableStateOf(addr != null) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(nearbyCategory) { if (nearbyCategory == null) runCatching { focus.requestFocus() } }
    Column(
        Modifier.fillMaxSize()
            .background(Brush.verticalGradient(listOf(NavColors.Night.copy(alpha = 0.97f), NavColors.Night.copy(alpha = 0.9f))))
            .statusBarsPadding().imePadding().padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        GlassPanel(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp), padding = 4.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Retour", tint = NavColors.Cyan) }
                if (detailed) {
                    Text(if (pickingOrigin) "Point de départ : recherche détaillée" else "Recherche détaillée", style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f).padding(vertical = 14.dp))
                } else TextField(
                    value = query.takeIf { addr == null } ?: "",
                    onValueChange = onQuery,
                    placeholder = { Text(nearbyCategory?.let { "${it.label} à proximité" } ?: if (pickingOrigin) "Point de départ…" else if (pickingStop) "Étape : ville ou adresse…" else "Rechercher une adresse, un lieu…") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                        cursorColor = NavColors.Cyan,
                    ),
                    modifier = Modifier.weight(1f).focusRequester(focus),
                )
                if (!detailed && query.isNotEmpty()) IconButton(onClick = { onQuery("") }) { Icon(Icons.Filled.Close, "Effacer", tint = NavColors.TextDim) }
                androidx.compose.material3.TextButton(onClick = {
                    detailed = !detailed
                    onQuery(if (detailed) fr.navgps.app.search.AddressQuery("", "", "").encode() else "")
                }) { Text(if (detailed) "Simple" else "Détaillée", color = NavColors.Orange) }
            }
        }
        if (detailed) {
            val a = addr ?: fr.navgps.app.search.AddressQuery("", "", "")
            val fieldColors = TextFieldDefaults.colors(
                focusedContainerColor = NavColors.Surface.copy(alpha = 0.8f), unfocusedContainerColor = NavColors.Surface.copy(alpha = 0.6f),
                cursorColor = NavColors.Cyan, focusedIndicatorColor = NavColors.Cyan,
            )
            GlassPanel(Modifier.fillMaxWidth(), padding = 10.dp) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextField(a.city, { onQuery(a.copy(city = it).encode()) }, label = { Text("Ville (seule : trouve la ville)") },
                        singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth().focusRequester(focus))
                    TextField(a.street, { onQuery(a.copy(street = it).encode()) }, label = { Text("Numéro et rue (facultatif)") },
                        singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth())
                    TextField(a.country, { onQuery(a.copy(country = it).encode()) }, label = { Text("Pays (facultatif)") },
                        singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth())
                }
            }
        }
        if (pickingOrigin) {
            Text("Choisissez le point de départ", color = NavColors.Cyan, style = MaterialTheme.typography.titleMedium)
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(NavColors.Surface.copy(alpha = 0.7f))
                    .clickable(onClick = onMyPosition).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(40.dp).clip(CircleShape).background(NavColors.Cyan.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.MyLocation, null, tint = NavColors.Cyan)
                }
                Spacer(Modifier.width(12.dp))
                Text("Ma position (GPS)", style = MaterialTheme.typography.titleMedium)
            }
        }
        if (pickingStop) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(NavColors.Surface.copy(alpha = 0.7f)).padding(12.dp)) {
                Text("Ajouter une étape", color = NavColors.Cyan, style = MaterialTheme.typography.titleMedium)
                Text("Une ville seule : l'itinéraire passe par la ville ou à côté (une sortie d'autoroute vers elle suffit), sans aller au centre-ville. " +
                    "Une adresse ou un lieu : l'itinéraire s'y arrête.", color = NavColors.TextDim, style = MaterialTheme.typography.bodySmall)
            }
        }
        CategoryChips(onPick = onCategory, selected = nearbyCategory)
        if (results.isEmpty() && onlineResults.isEmpty() && !pickingOrigin && !(idle && (places.history.isNotEmpty() || places.favorites.isNotEmpty()))) {
            Box(Modifier.fillMaxWidth().padding(top = 40.dp), contentAlignment = Alignment.Center) {
                Text(
                    if (query.isBlank() && nearbyCategory == null) "Tapez une adresse : « 12 rue Victor Hugo Lyon »"
                    else "Aucun résultat dans les régions installées",
                    color = NavColors.TextDim, style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (idle) {
                // Trajets réellement parcourus : tracé GPS, bilan des écarts, rejouer
                if (onOpenTrips != null && !pickingOrigin && !pickingStop) item(key = "trips-link") {
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(NavColors.Glass)
                        .border(1.dp, NavColors.GlassBorder, RoundedCornerShape(14.dp)).clickable(onClick = onOpenTrips).padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Route, null, tint = NavColors.Orange)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Mes trajets parcourus", style = MaterialTheme.typography.titleMedium)
                            Text("Tracé GPS réel, bilan des écarts, rejouer", color = NavColors.TextDim, style = MaterialTheme.typography.bodySmall)
                        }
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = NavColors.TextDim)
                    }
                }
                favoriteItems(places, favCategory, { favCategory = it }, onPickFavorite, onManagePlaces)
                historyItems(places.history.take(12), onPickHistory, onRemoveHistory)
            } else if (nearbyCategory == null) {
                historyItems(historyMatches, onPickHistory, onRemoveHistory)
            }
            items(results, key = { "${it.name}|${it.detail}|${it.location}" }) { p -> ResultRow(p) { onPick(p) } }
            // Recherche en ligne : seulement sur demande, quand le lieu n'est pas trouvé hors ligne
            if (!idle && nearbyCategory == null) {
                item(key = "online") { OnlineSearchCard(results.isEmpty(), onlineSearching, onlineMessage, onSearchOnline) }
                items(onlineResults, key = { "web|${it.name}|${it.detail}|${it.location}" }) { p -> ResultRow(p) { onPick(p) } }
            }
        }
    }
}

@Composable
private fun ResultRow(p: Place, onClick: () -> Unit) {
    val (icon, tint) = when (p.kind) {
        PlaceKind.CITY -> Icons.Filled.LocationCity to NavColors.Cyan
        PlaceKind.STREET -> Icons.Filled.Signpost to NavColors.Sky
        PlaceKind.ADDRESS -> Icons.Filled.Home to NavColors.Electric
        PlaceKind.POI -> (p.category ?: PoiCategory.OTHER).let { it.icon() to it.color() }
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(NavColors.Surface.copy(alpha = 0.7f))
            .clickable(onClick = onClick).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(tint.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = tint)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(p.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val detail = if (p.detail.contains(" · ") || p.onlineSource != null) p.detail
                else listOfNotNull(p.category?.label?.takeIf { p.kind == PlaceKind.POI }, p.detail.ifBlank { null }).joinToString(" · ")
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = NavColors.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            p.onlineSource?.let { Text("En ligne · $it", style = MaterialTheme.typography.labelSmall, color = NavColors.Orange) }
        }
        p.distanceMeters?.let { Text(Format.distanceShort(it), color = NavColors.Amber, style = MaterialTheme.typography.labelLarge) }
    }
}

/** Réglage rapide du son : couper / remettre la voix, volume de la voix, volume du téléphone. */
@Composable
fun VolumeDialog(enabled: Boolean, volume: Float, onEnabled: (Boolean) -> Unit, onVolume: (Float) -> Unit, onTest: () -> Unit,
                 onPhoneVolume: () -> Unit, onDismiss: () -> Unit) {
    var v by remember(volume) { mutableFloatStateOf(volume) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = NavColors.Night,
        title = { Text("Volume du guidage", color = NavColors.Text) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (enabled) NavColors.Surface else NavColors.Danger)
                    .clickable { onEnabled(!enabled) }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (enabled) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff, null, tint = Color.White)
                    Spacer(Modifier.width(12.dp))
                    Text(if (enabled) "Voix active · toucher pour couper" else "Voix coupée · toucher pour remettre", color = Color.White,
                        style = MaterialTheme.typography.titleMedium)
                }
                Text("Volume de la voix : ${(v * 100).toInt()} %", color = NavColors.Text, style = MaterialTheme.typography.bodyLarge)
                androidx.compose.material3.Slider(value = v, onValueChange = { v = it }, valueRange = 0.3f..2f,
                    onValueChangeFinished = { onVolume(v); onTest() }, enabled = enabled)
                Text("Au-delà de 100 %, la voix est renforcée.", color = NavColors.TextDim, style = MaterialTheme.typography.bodySmall)
                androidx.compose.material3.OutlinedButton(onClick = onPhoneVolume, modifier = Modifier.fillMaxWidth()) {
                    Text("Volume du téléphone…")
                }
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("OK") } },
    )
}

/** Signal GPS perdu : bandeau rouge qui clignote tant que la position n'est pas revenue. */
@Composable
fun GpsLostBanner() {
    val blink = androidx.compose.animation.core.rememberInfiniteTransition(label = "gps")
    val alpha by blink.animateFloat(1f, 0.25f,
        androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(500),
            androidx.compose.animation.core.RepeatMode.Reverse), label = "gpsAlpha")
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color(0xFFD32F2F).copy(alpha = 0.35f + 0.6f * alpha))
            .border(2.dp, Color.White.copy(alpha = alpha), RoundedCornerShape(16.dp)).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Filled.GpsOff, null, tint = Color.White, modifier = Modifier.size(30.dp))
        Spacer(Modifier.width(10.dp))
        Text("Signal GPS perdu", color = Color.White, style = MaterialTheme.typography.titleLarge,
            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
    }
}

/** Météo défavorable droit devant : signal rouge clignotant pendant l'annonce et 10 s après (appui = fermer). */
@Composable
fun WeatherAlertBanner(text: String, onClick: () -> Unit = {}) {
    val blink = androidx.compose.animation.core.rememberInfiniteTransition(label = "meteo")
    val alpha by blink.animateFloat(1f, 0.25f,
        androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(450),
            androidx.compose.animation.core.RepeatMode.Reverse), label = "meteoAlpha")
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color(0xFFD32F2F).copy(alpha = 0.35f + 0.6f * alpha))
            .border(2.dp, Color.White.copy(alpha = alpha), RoundedCornerShape(16.dp)).clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Warning, null, tint = Color.White, modifier = Modifier.size(32.dp))
        Spacer(Modifier.width(10.dp))
        Text(text, color = Color.White, style = MaterialTheme.typography.titleLarge,
            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
    }
}

// ---------------- Boutons flottants ----------------

@Composable
fun MapFabs(
    modifier: Modifier, following: Boolean, map3d: Boolean, showRegions: Boolean, headingUp: Boolean = false,
    onRecenter: () -> Unit, onToggle3d: () -> Unit, onRegions: () -> Unit,
    traffic: Boolean = false, onTraffic: () -> Unit = {},
    weather: Boolean = false, onWeather: (() -> Unit)? = null,
    muted: Boolean = false, onVolume: (() -> Unit)? = null,
    extra: (@Composable () -> Unit)? = null,
    /** Partie affichée : tout, seulement le son (+ simulation), ou tout sauf le son (navigation : gauche / droite). */
    part: FabPart = FabPart.ALL,
    /** Nombre de colonnes (2 si la place manque en hauteur). */
    columns: Int = 1,
) {
    val buttons = buildList<@Composable () -> Unit> {
        if (part != FabPart.MAIN) {
            extra?.let { add(it) }
            // Volume de la voix : couper ou régler (rouge quand la voix est coupée)
            if (onVolume != null) add {
                if (muted) Box(Modifier.size(54.dp).shadow(14.dp, CircleShape).clip(CircleShape).background(NavColors.Danger)
                    .border(1.dp, NavColors.GlassBorder, CircleShape).clickable(onClick = onVolume), contentAlignment = Alignment.Center) {
                    Icon(Icons.AutoMirrored.Filled.VolumeOff, "Voix coupée", tint = Color.White)
                } else RoundFab(Icons.AutoMirrored.Filled.VolumeUp, "Volume", onClick = onVolume)
            }
        }
        if (part != FabPart.VOLUME) {
            // Trafic en temps réel : un appui l'affiche, un autre le masque
            add { RoundFab(Icons.Filled.Traffic, if (traffic) "Masquer le trafic" else "Afficher le trafic", active = traffic, onClick = onTraffic) }
            // Météo sur le trajet : un appui l'active, un autre la coupe (coupée = aucune connexion météo)
            if (onWeather != null) add { RoundFab(Icons.Filled.Cloud, if (weather) "Couper la météo" else "Activer la météo", active = weather, onClick = onWeather) }
            add { RoundFab(Icons.Filled.ViewInAr, if (map3d) "3D" else "2D", active = map3d, onClick = onToggle3d) }
            if (showRegions) add { RoundFab(Icons.Filled.Download, "Cartes", onClick = onRegions) }
            // Gris : la carte ne suit pas · bleu + cible : suit, nord en haut · bleu + flèche : suit, sens de la marche
            add {
                RoundFab(if (following && headingUp) Icons.Filled.Navigation else Icons.Filled.MyLocation,
                    when { !following -> "Recentrer sur ma position"; headingUp -> "Sens de la marche (toucher : nord en haut)"; else -> "Nord en haut (toucher : sens de la marche)" },
                    active = following, onClick = onRecenter)
            }
        }
    }
    if (columns <= 1 || buttons.size < 2) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) { buttons.forEach { it() } }
    } else {
        val perCol = (buttons.size + columns - 1) / columns
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Bottom) {
            buttons.chunked(perCol).forEach { col -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { col.forEach { it() } } }
        }
    }
}

enum class FabPart { ALL, VOLUME, MAIN }

@Composable
fun RoundFab(icon: ImageVector, label: String, active: Boolean = false, onClick: () -> Unit) {
    val bg by animateColorAsState(if (active) NavColors.Electric else NavColors.Glass, label = "fab")
    Box(
        Modifier.size(54.dp).shadow(14.dp, CircleShape, spotColor = NavColors.Electric).clip(CircleShape)
            .background(bg).border(1.dp, NavColors.GlassBorder, CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, tint = Color.White) }
}

// ---------------- Fiche lieu ----------------

@Composable
fun PlaceCard(
    place: Place, error: String?, onRoute: () -> Unit, onClose: () -> Unit, onStartHere: () -> Unit = {},
    favorite: Boolean = false, onSave: () -> Unit = {}, warning: String? = null, onOpenRegions: () -> Unit = {},
) {
    GlassPanel(Modifier.fillMaxWidth(), padding = 18.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(place.name, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull(place.category?.label, place.detail.ifBlank { null }).joinToString(" · "),
                        color = NavColors.TextDim, style = MaterialTheme.typography.bodyMedium)
                }
                IconButton(onClick = onSave) {
                    Icon(if (favorite) Icons.Filled.Star else Icons.Filled.StarBorder, "Enregistrer", tint = NavColors.Amber)
                }
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Fermer", tint = NavColors.TextDim) }
            }
            warning?.let { MissingMapWarning(it, onOpenRegions) }
            place.distanceMeters?.let {
                Text("À ${Format.distanceShort(it)} à vol d'oiseau", color = NavColors.Amber, style = MaterialTheme.typography.labelLarge)
            }
            error?.let { Text(it, color = NavColors.Danger, style = MaterialTheme.typography.bodyMedium) }
            GradientButton("Itinéraire vers ce lieu", Icons.Filled.Navigation, onClick = onRoute, modifier = Modifier.fillMaxWidth())
            OutlinedButton(onClick = onStartHere, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth().height(48.dp)) {
                Icon(Icons.Filled.TripOrigin, null, tint = NavColors.Cyan)
                Spacer(Modifier.width(8.dp))
                Text("Définir comme point de départ", color = NavColors.Cyan)
            }
        }
    }
}

/** Avertissement « carte non téléchargée » avec accès direct aux cartes. */
@Composable
fun MissingMapWarning(text: String, onOpenRegions: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(NavColors.Orange.copy(alpha = 0.16f))
            .border(1.dp, NavColors.Orange.copy(alpha = 0.6f), RoundedCornerShape(14.dp)).padding(start = 12.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Warning, null, tint = NavColors.Orange, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, color = NavColors.Text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        androidx.compose.material3.TextButton(onClick = onOpenRegions) { Text("Cartes", color = NavColors.Orange, fontWeight = FontWeight.Bold) }
    }
}

@Composable
fun GradientButton(text: String, icon: ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier, warm: Boolean = false, enabled: Boolean = true) {
    Button(
        onClick = onClick, enabled = enabled,
        colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent, disabledContainerColor = NavColors.SurfaceHigh),
        contentPadding = PaddingValues(0.dp), shape = RoundedCornerShape(18.dp),
        modifier = modifier.height(56.dp),
    ) {
        Box(
            Modifier.fillMaxSize().background(if (enabled) (if (warm) NavColors.warmGradient else NavColors.accentGradient) else Brush.horizontalGradient(listOf(NavColors.SurfaceHigh, NavColors.SurfaceHigh))),
            contentAlignment = Alignment.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, tint = Color.White)
                Spacer(Modifier.width(10.dp))
                Text(text, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp)
            }
        }
    }
}

// ---------------- Aperçu de l'itinéraire ----------------

@Composable
fun RoutePreviewSheet(
    state: MapUiState, onMode: (TravelMode) -> Unit, onStart: () -> Unit, onSimulate: () -> Unit, onClose: () -> Unit,
    onPickOrigin: () -> Unit = {},
    onSave: () -> Unit = {},
    onOpenRegions: () -> Unit = {},
    onInfo: () -> Unit = {},
    onOption: (Int) -> Unit = {},
    vehicle: fr.navgps.app.routing.Vehicle? = null,
    collapsed: Boolean = false,
    onToggleCollapse: () -> Unit = {},
    tollRate: Double = 0.11,
    dangerZones: Boolean = true,
    onAddStop: () -> Unit = {},
    onRemoveStop: (Int) -> Unit = {},
) {
    if (collapsed) {
        CollapsedRouteBar(state, vehicle, onStart, onSimulate, onToggleCollapse, tollRate, dangerZones)
        return
    }
    GlassPanel(Modifier.fillMaxWidth(), padding = 18.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Vers", style = MaterialTheme.typography.labelSmall, color = NavColors.TextDim)
                    Text(state.selected?.name ?: "", style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val addr = state.selectedAddress ?: state.selected?.let { p -> listOf(p.name, p.detail).filter { it.isNotBlank() }.joinToString(", ") }
                    val rest = addr?.removePrefix((state.selected?.name ?: "") + ", ")
                    if (rest != null && rest != state.selected?.name) Text(rest, style = MaterialTheme.typography.bodySmall, color = NavColors.TextDim, maxLines = 3)
                }
                IconButton(onClick = onToggleCollapse) {
                    Icon(Icons.Filled.KeyboardArrowDown, "Replier pour voir la carte", tint = NavColors.Cyan, modifier = Modifier.size(32.dp))
                }
                IconButton(onClick = onSave) { Icon(Icons.Filled.StarBorder, "Enregistrer", tint = NavColors.Amber) }
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Fermer", tint = NavColors.TextDim) }
            }
            (state.originWarning ?: state.placeWarning)?.let { MissingMapWarning(it, onOpenRegions) }
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(NavColors.Surface.copy(alpha = 0.6f))
                    .clickable(onClick = onPickOrigin).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(if (state.origin == null) Icons.Filled.MyLocation else Icons.Filled.TripOrigin, null, tint = NavColors.Cyan, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("Départ", style = MaterialTheme.typography.labelSmall, color = NavColors.TextDim)
                    Text(state.origin?.name ?: "Ma position", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Icon(Icons.Filled.Edit, "Changer le départ", tint = NavColors.TextDim, modifier = Modifier.size(20.dp))
            }
            StopsEditor(state.stops, onAddStop, onRemoveStop)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TravelMode.entries.forEach { m ->
                    val r = state.routes[m]
                    ModeTile(
                        mode = m, selected = m == state.mode, loading = state.routing || m in state.modesLoading,
                        primary = r?.let { Format.durationShort(it.durationMillis) } ?: if (state.routing || m in state.modesLoading) "…" else "—",
                        secondary = r?.let { Format.distanceShort(it.distanceMeters) } ?: "",
                        onClick = { onMode(m) }, modifier = Modifier.weight(1f),
                    )
                }
            }
            if (state.routing) state.routingNote?.let { Text(it, color = NavColors.TextDim, style = MaterialTheme.typography.bodySmall) }
            state.routeError?.let { e ->
                if (e.startsWith(MISSING_PREFIX)) MissingMapWarning(e, onOpenRegions) else Text(e, color = NavColors.Danger)
            }
            if (state.mode == TravelMode.CAR && state.loadingOptions) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = NavColors.Cyan)
                    Spacer(Modifier.width(8.dp))
                    Text("Recherche d'autres itinéraires…", color = NavColors.TextDim, style = MaterialTheme.typography.labelMedium)
                }
            }
            if (state.mode == TravelMode.CAR && state.carOptions.size > 1) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    state.carOptions.forEachIndexed { i, r ->
                        RouteOptionRow(r, state.optionInfos.getOrNull(i), fuelSummary(r, vehicle, state.fuelQuote), selected = r === state.route,
                            fastest = state.carOptions.minOf { it.durationMillis }, tollRate = tollRate, dangerZones = dangerZones) { onOption(i) }
                    }
                }
            }
            state.route?.let { r ->
                // Avec un retard connu (TomTom), l'heure d'arrivée en tient compte
                val delay = if (r.mode == TravelMode.CAR) state.traffic?.delayMillis?.takeIf { it >= 2 * 60_000 } ?: 0L else 0L
                val arrival = java.time.LocalTime.now().plusSeconds((r.durationMillis + delay) / 1000)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Arrivée prévue à %02dh%02d".format(arrival.hour, arrival.minute) + (if (delay > 0) " (avec le trafic)" else ""), color = NavColors.Amber, style = MaterialTheme.typography.labelLarge)
                        // Circulation en temps réel (TomTom)
                        if (r.mode == TravelMode.CAR) TrafficLine(state)
                        if (r.mainRoads) Text("Par les grands axes", color = NavColors.Cyan, style = MaterialTheme.typography.labelSmall)
                        if (state.carOptions.size <= 1) fuelSummary(r, vehicle, state.fuelQuote)?.let {
                            Text("⛽ $it", color = NavColors.Amber, style = MaterialTheme.typography.labelSmall)
                        }
                        if (state.carOptions.size <= 1) {
                            val info = state.routeInfos[state.mode]
                            val facts = listOfNotNull(
                                if (r.mode == TravelMode.CAR) fr.navgps.app.routing.TripFacts.tolls(info, tollRate) else null,
                                fr.navgps.app.routing.TripFacts.cameras(info, r, dangerZones))
                            if (facts.isNotEmpty()) Text(facts.joinToString(" · "), color = NavColors.TextDim, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    androidx.compose.material3.TextButton(onClick = onInfo) {
                        Icon(Icons.Filled.Info, null, tint = NavColors.Cyan, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Infos du trajet", color = NavColors.Cyan)
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                GradientButton("Démarrer", Icons.Filled.PlayArrow, onClick = onStart, enabled = state.route != null, modifier = Modifier.weight(1f))
                OutlinedButton(
                    onClick = onSimulate, enabled = state.route != null, shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.height(56.dp),
                ) {
                    Icon(Icons.Filled.Slideshow, null, tint = NavColors.Orange)
                    Spacer(Modifier.width(6.dp))
                    Text("Simuler", color = NavColors.Orange)
                }
            }
        }
    }
}

@Composable
private fun ModeTile(
    mode: TravelMode, selected: Boolean, loading: Boolean, primary: String, secondary: String,
    onClick: () -> Unit, modifier: Modifier,
) {
    val border by animateColorAsState(if (selected) NavColors.Cyan else NavColors.GlassBorder, label = "mode")
    Column(
        modifier.clip(RoundedCornerShape(18.dp))
            .background(if (selected) NavColors.Electric.copy(alpha = 0.18f) else NavColors.Surface.copy(alpha = 0.6f))
            .border(1.5.dp, border, RoundedCornerShape(18.dp)).clickable(onClick = onClick).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(when (mode) { TravelMode.CAR -> Icons.Filled.DirectionsCar; TravelMode.FOOT -> Icons.AutoMirrored.Filled.DirectionsWalk; TravelMode.BIKE -> Icons.AutoMirrored.Filled.DirectionsBike }, null,
                tint = if (selected) NavColors.Cyan else NavColors.TextDim)
            Spacer(Modifier.width(6.dp))
            Text(mode.label, style = MaterialTheme.typography.labelLarge, color = NavColors.TextDim)
            if (loading) { Spacer(Modifier.weight(1f)); CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = NavColors.Cyan) }
        }
        Text(primary, style = MaterialTheme.typography.titleLarge, color = NavColors.Text, maxLines = 1)
        Text(secondary, style = MaterialTheme.typography.bodyMedium, color = NavColors.TextDim)
    }
}

// ---------------- Aucune région ----------------

@Composable
fun NoRegionState(onOpenRegions: () -> Unit, onOpenSettings: () -> Unit) {
    AppBackground(dim = 0.35f) {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(20.dp),
            verticalArrangement = Arrangement.Bottom,
        ) {
            GlassPanel(Modifier.fillMaxWidth(), padding = 22.dp) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Map, null, tint = NavColors.Cyan, modifier = Modifier.size(30.dp))
                        Spacer(Modifier.width(10.dp))
                        Text("Bienvenue dans NavGPS Pro", style = MaterialTheme.typography.titleLarge)
                    }
                    Text(
                        "Pour naviguer sans Internet, installez d'abord une région : carte, itinéraires et recherche d'adresses seront ensuite disponibles hors ligne.",
                        color = NavColors.TextDim, style = MaterialTheme.typography.bodyMedium,
                    )
                    val ctx = androidx.compose.ui.platform.LocalContext.current
                    val imp = (ctx.applicationContext as fr.navgps.app.NavGpsApp).navgpsImport
                    androidx.compose.runtime.LaunchedEffect(Unit) { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { imp.refresh() } }
                    val fromNavGps = imp.available.collectAsState().value.orEmpty()
                    if (fromNavGps.isNotEmpty()) Text(
                        "NavGPS est installé avec ${fromNavGps.size} carte${if (fromNavGps.size > 1) "s" else ""} : vous pourrez les reprendre sans les retélécharger.",
                        color = NavColors.Orange, style = MaterialTheme.typography.bodyMedium,
                    )
                    GradientButton(if (fromNavGps.isNotEmpty()) "Reprendre les cartes de NavGPS" else "Télécharger une région", Icons.Filled.Download, onClick = onOpenRegions, modifier = Modifier.fillMaxWidth())
                    Row(Modifier.fillMaxWidth().clickable(onClick = onOpenSettings).padding(6.dp), horizontalArrangement = Arrangement.Center) {
                        Icon(Icons.Filled.Explore, null, tint = NavColors.Orange, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Réglages, voix et véhicule", color = NavColors.Orange, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}

/** Petit point lumineux animé (utilisé pendant les chargements). */
@Composable
fun PulseDot(color: Color = NavColors.Cyan) {
    val t = rememberInfiniteTransition(label = "pulse")
    val a by t.animateFloat(0.3f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "a")
    Box(Modifier.size(10.dp).clip(CircleShape).background(color.copy(alpha = a)))
}


/** Un des itinéraires proposés : durée, distance, péages, part des grands axes et des petites routes. */
@Composable
private fun RouteOptionRow(r: fr.navgps.app.routing.Route, info: fr.navgps.app.routing.RouteInfo?, fuel: String?, selected: Boolean, fastest: Long,
                           tollRate: Double = 0.11, dangerZones: Boolean = true, onClick: () -> Unit) {
    val border by animateColorAsState(if (selected) NavColors.Cyan else NavColors.GlassBorder, label = "opt")
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(if (selected) NavColors.Electric.copy(alpha = 0.18f) else NavColors.Surface.copy(alpha = 0.6f))
            .border(1.5.dp, border, RoundedCornerShape(14.dp)).clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(r.label.ifEmpty { "Itinéraire" }, color = if (selected) NavColors.Cyan else NavColors.TextDim, style = MaterialTheme.typography.labelMedium)
            val details = buildList {
                if (info == null) add("analyse…")
                else {
                    val main = (info.mainShare * 100).toInt()
                    add("grands axes $main %")
                    add("petites routes ${100 - main} %")
                }
            }
            Text(details.joinToString(" · "), color = NavColors.TextDim, style = MaterialTheme.typography.bodySmall, maxLines = 2)
            if (info != null) {
                val facts = listOfNotNull(fr.navgps.app.routing.TripFacts.tolls(info, tollRate)?.let { "🛣 $it" },
                    fr.navgps.app.routing.TripFacts.cameras(info, r, dangerZones)?.let { "⚠ $it" })
                if (facts.isNotEmpty()) Text(facts.joinToString("   "), color = NavColors.Text, style = MaterialTheme.typography.bodySmall, maxLines = 2)
            }
            fuel?.let { Text("⛽ $it", color = NavColors.Amber, style = MaterialTheme.typography.bodySmall) }
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(Format.durationShort(r.durationMillis), style = MaterialTheme.typography.titleMedium,
                color = if (r.durationMillis == fastest) NavColors.Success else NavColors.Text, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
            Text(Format.distanceShort(r.distanceMeters), style = MaterialTheme.typography.bodySmall, color = NavColors.TextDim)
        }
    }
}


/** Retard dû à la circulation (TomTom) sur l'itinéraire affiché, ou état de la vérification. */
@Composable
private fun TrafficLine(state: MapUiState) {
    val t = state.traffic
    when {
        t != null -> Text("🚦 " + t.label,
            color = if (t.delayMillis < 2 * 60_000) NavColors.Success else if (t.heavy) NavColors.Danger else NavColors.Amber,
            style = MaterialTheme.typography.labelLarge)
        state.trafficChecking -> Text("🚦 Vérification de la circulation…", color = NavColors.TextDim, style = MaterialTheme.typography.labelSmall)
        state.trafficError != null -> Text("🚦 ${state.trafficError}", color = NavColors.TextDim, style = MaterialTheme.typography.labelSmall)
    }
}

/** Panneau replié : la carte reste visible pour étudier l'itinéraire choisi (comme Maps). */
@Composable
private fun CollapsedRouteBar(
    state: MapUiState, vehicle: fr.navgps.app.routing.Vehicle?, onStart: () -> Unit, onSimulate: () -> Unit, onExpand: () -> Unit,
    tollRate: Double = 0.11, dangerZones: Boolean = true,
) {
    GlassPanel(Modifier.fillMaxWidth(), padding = 12.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth().clickable(onClick = onExpand), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    val r = state.route
                    Text(state.selected?.name ?: "", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (r != null) {
                        val parts = listOfNotNull(Format.durationShort(r.durationMillis), Format.distanceShort(r.distanceMeters), r.label.takeIf { it.isNotEmpty() })
                        Text(parts.joinToString(" · "), color = NavColors.Cyan, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                        if (r.mode == TravelMode.CAR) TrafficLine(state)
                        fuelSummary(r, vehicle, state.fuelQuote)?.let { Text("⛽ $it", color = NavColors.Amber, style = MaterialTheme.typography.labelSmall) }
                        val info = state.routeInfos[state.mode]
                        val facts = listOfNotNull(if (r.mode == TravelMode.CAR) fr.navgps.app.routing.TripFacts.tolls(info, tollRate) else null,
                            fr.navgps.app.routing.TripFacts.cameras(info, r, dangerZones))
                        if (facts.isNotEmpty()) Text(facts.joinToString(" · "), color = NavColors.TextDim, style = MaterialTheme.typography.labelSmall)
                    }
                }
                Icon(Icons.Filled.KeyboardArrowUp, "Déplier les itinéraires", tint = NavColors.Cyan, modifier = Modifier.size(34.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                GradientButton("Démarrer", Icons.Filled.PlayArrow, onClick = onStart, enabled = state.route != null, modifier = Modifier.weight(1f))
                OutlinedButton(onClick = onSimulate, enabled = state.route != null, shape = RoundedCornerShape(18.dp), modifier = Modifier.height(56.dp)) {
                    Icon(Icons.Filled.Slideshow, null, tint = NavColors.Orange)
                }
            }
        }
    }
}


/** Étapes du trajet : liste ordonnée, suppression, et bouton « Ajouter une étape ». */
@Composable
private fun StopsEditor(stops: List<Place>, onAdd: () -> Unit, onRemove: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        stops.forEachIndexed { i, p ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(NavColors.Surface.copy(alpha = 0.6f))
                    .padding(start = 12.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(24.dp).clip(CircleShape).background(NavColors.Orange), contentAlignment = Alignment.Center) {
                    Text("${i + 1}", color = Color.White, style = MaterialTheme.typography.labelLarge, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(p.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (p.kind == PlaceKind.CITY) "Passer par la ville" else "Arrêt à cette adresse",
                        color = NavColors.TextDim, style = MaterialTheme.typography.labelSmall)
                }
                IconButton(onClick = { onRemove(i) }) { Icon(Icons.Filled.Close, "Retirer l'étape", tint = NavColors.TextDim) }
            }
        }
        Row(
            Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onAdd).padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.AddLocationAlt, null, tint = NavColors.Orange, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(6.dp))
            Text("Ajouter une étape", color = NavColors.Orange, style = MaterialTheme.typography.labelLarge)
        }
    }
}


/** Proposition de recherche en ligne, avec ce qui est envoyé (le texte tapé, rien d'autre). */
@Composable
private fun OnlineSearchCard(nothingOffline: Boolean, searching: Boolean, message: String?, onSearch: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(NavColors.Surface.copy(alpha = 0.55f))
            .border(1.dp, NavColors.GlassBorder, RoundedCornerShape(18.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(if (nothingOffline) "Introuvable dans les cartes installées." else "Pas le bon lieu ?",
            style = MaterialTheme.typography.titleSmall, color = NavColors.Text)
        Row(
            Modifier.clip(RoundedCornerShape(14.dp)).background(NavColors.Orange.copy(alpha = 0.18f))
                .border(1.dp, NavColors.Orange, RoundedCornerShape(14.dp)).clickable(enabled = !searching, onClick = onSearch)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (searching) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = NavColors.Orange)
            else Icon(Icons.Filled.TravelExplore, null, tint = NavColors.Orange, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(if (searching) "Recherche en ligne…" else "Chercher en ligne (OpenStreetMap)", color = NavColors.Orange,
                style = MaterialTheme.typography.labelLarge, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
        }
        Text("Seul le texte tapé est envoyé, à OpenStreetMap puis si besoin à la Base Adresse Nationale. " +
            "Ni votre position, ni votre identité, ni aucune autre donnée.", style = MaterialTheme.typography.labelSmall, color = NavColors.TextDim)
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = if (it.startsWith("Résultats")) NavColors.Cyan else NavColors.TextDim) }
    }
}

/** Trajet GPS enregistré affiché sur la carte : comparaison avec l'itinéraire prévu, et bouton pour le rejouer. */
@Composable
fun TrackViewCard(tv: TrackView, onReplay: () -> Unit, onClose: () -> Unit) {
    GlassPanel(Modifier.fillMaxWidth(), padding = 18.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(tv.title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(java.text.SimpleDateFormat("EEEE d MMMM yyyy, HH'h'mm", java.util.Locale.FRANCE).format(java.util.Date(tv.startedAt)),
                        color = NavColors.TextDim, style = MaterialTheme.typography.bodyMedium)
                }
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Fermer", tint = NavColors.TextDim) }
            }
            val rep = tv.report
            if (rep != null) {
                Text("Bilan par rapport à l'itinéraire prévu", color = NavColors.Cyan, style = MaterialTheme.typography.labelLarge)
                Column(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    TrackReportText.details(rep).forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
                }
            } else {
                val min = (tv.durationMs / 60_000L)
                val dur = if (min >= 60) "${min / 60} h ${"%02d".format(min % 60)}" else "$min min"
                Text("Parcouru : ${Format.distanceShort(tv.realMeters)} en $dur" +
                    (tv.plannedMeters?.let { " · prévu ${Format.distanceShort(it)}" } ?: ""), style = MaterialTheme.typography.bodyLarge)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(width = 22.dp, height = 5.dp).clip(RoundedCornerShape(3.dp)).background(Color(0xFF4C8DF6)))
                Spacer(Modifier.width(6.dp))
                Text("prévu", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.width(16.dp))
                Box(Modifier.size(width = 22.dp, height = 5.dp).clip(RoundedCornerShape(3.dp)).background(Color(0xFFFF8A1F)))
                Spacer(Modifier.width(6.dp))
                Text("réel", style = MaterialTheme.typography.labelLarge)
            }
            if (tv.canReplay) GradientButton("Rejouer ce trajet", Icons.Filled.PlayArrow, onClick = onReplay, modifier = Modifier.fillMaxWidth())
            else Text("L'itinéraire prévu n'a pas été gardé : ce trajet ne peut pas être rejoué.", color = NavColors.TextDim,
                style = MaterialTheme.typography.bodySmall)
        }
    }
}

package fr.navgps.app.ui.map

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EvStation
import androidx.compose.material.icons.filled.LocalCafe
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.navgps.app.roadbook.RoadbookBuilder
import fr.navgps.app.routing.Route
import fr.navgps.app.routing.RouteInfo
import fr.navgps.app.routing.RoutePoi
import fr.navgps.app.ui.theme.NavColors

/**
 * Avant le départ : « Voulez-vous vous arrêter ? » (plein de carburant ou de GPL, recharge, pause sur une aire),
 * puis, pour chaque oui, la liste des lieux sur le trajet (adresse, localité, distance depuis le départ, heure
 * de passage) où l'on choisit son arrêt. Chaque arrêt a sa durée (valeurs proposées ou durée libre). Les arrêts choisis deviennent des étapes du trajet et du carnet de route.
 */
@Composable
fun StopsDialog(
    route: Route,
    info: RouteInfo,
    onSkip: () -> Unit,
    onConfirm: (List<fr.navgps.app.ui.map.StopChoice>) -> Unit,
    onDismiss: () -> Unit,
    /** Prix du carburant de « Ma voiture » par station (vide : pas de prix connus). */
    prices: Map<fr.navgps.app.core.LatLon, Double> = emptyMap(),
    /** Clé du carburant dans le flux officiel (« gazole »…). */
    priceKey: String? = null,
    /** Prix de toutes les stations (flux officiel). */
    index: fr.navgps.app.data.FuelPrices.PriceIndex? = null,
) {
    val departMillis = remember { System.currentTimeMillis() }
    var step by remember { mutableIntStateOf(1) }
    var wantFuel by remember { mutableStateOf(false) }
    var lpgOnly by remember { mutableStateOf(false) }
    var wantCharge by remember { mutableStateOf(false) }
    var wantRest by remember { mutableStateOf(false) }
    var fuelMinutes by remember { mutableIntStateOf(10) }
    var chargeMinutes by remember { mutableIntStateOf(30) }
    var restMinutes by remember { mutableIntStateOf(15) }
    var fuelPick by remember { mutableStateOf<RoutePoi?>(null) }
    var chargePick by remember { mutableStateOf<RoutePoi?>(null) }
    var restPick by remember { mutableStateOf<RoutePoi?>(null) }

    // Stations : celles au bord de la route et les aires qui ont une station
    val fuels = remember(info) {
        (info.fuel + info.areas.filter { 'F' in it.services || 'G' in it.services })
            .distinctBy { "%.3f,%.3f".format(it.location.lat, it.location.lon) }.sortedBy { it.atMeters }
    }
    val chargers = remember(info) { (info.chargingOnRoute + info.nearbyCharging).sortedBy { it.atMeters } }
    val areas = remember(info) { info.areas.sortedBy { it.atMeters } }
    val hasLpg = fuels.any { it.hasLpg } || info.nearbyLpg.isNotEmpty()

    fun clock(m: Double): String {
        val c = java.util.Calendar.getInstance().apply { timeInMillis = departMillis + RoadbookBuilder.timeAt(route, m) }
        return "%02dh%02d".format(c.get(java.util.Calendar.HOUR_OF_DAY), c.get(java.util.Calendar.MINUTE))
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = NavColors.Navy,
        title = { Text(if (step == 1) "Des arrêts sur le trajet ?" else "Choisissez vos arrêts") },
        text = {
            if (step == 1) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Indiquez où vous voulez vous arrêter : le trajet passera par là et le carnet de route en tiendra compte.",
                    color = NavColors.TextDim, style = MaterialTheme.typography.bodySmall)
                Ask(wantFuel, { wantFuel = it }, Icons.Filled.LocalGasStation, NavColors.Amber,
                    if (hasLpg) "Faire le plein (carburant ou GPL)" else "Faire le plein de carburant",
                    if (fuels.isEmpty()) "Aucune station connue sur le trajet" else "${fuels.size} station${if (fuels.size > 1) "s" else ""} sur le trajet",
                    enabled = fuels.isNotEmpty() || info.nearbyLpg.isNotEmpty())
                if (wantFuel) DurationPicker("Durée de l'arrêt (plein, pause éventuelle)", fuelMinutes, listOf(5, 10, 15, 20, 30)) { fuelMinutes = it }
                Ask(wantCharge, { wantCharge = it }, Icons.Filled.EvStation, EvColor, "Recharger (borne électrique)",
                    if (chargers.isEmpty()) "Aucune borne connue sur le trajet" else "${chargers.size} point${if (chargers.size > 1) "s" else ""} de recharge",
                    enabled = chargers.isNotEmpty())
                if (wantCharge) DurationPicker("Durée de la recharge", chargeMinutes, listOf(15, 20, 30, 45, 60, 90)) { chargeMinutes = it }
                Ask(wantRest, { wantRest = it }, Icons.Filled.LocalCafe, NavColors.Success, "Faire une pause sur une aire",
                    if (areas.isEmpty()) "Aucune aire connue sur le trajet" else "${areas.size} aire${if (areas.size > 1) "s" else ""} sur le trajet",
                    enabled = areas.isNotEmpty())
                if (wantRest) DurationPicker("Durée de la pause", restMinutes, listOf(10, 15, 20, 30, 45, 60)) { restMinutes = it }
            } else LazyColumn(Modifier.heightIn(max = 460.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (wantFuel) {
                    item { Header("Station-service · arrêt de ${minutesText(fuelMinutes)}", Icons.Filled.LocalGasStation, NavColors.Amber) }
                    if (hasLpg) item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            FilterChip(selected = lpgOnly, onClick = { lpgOnly = !lpgOnly }, label = { Text("GPL seulement") })
                        }
                    }
                    val list = (if (lpgOnly) fuels.filter { it.hasLpg } + info.nearbyLpg else fuels).sortedBy { it.atMeters }
                    if (list.isEmpty()) item { Text("Aucune station GPL sur le trajet.", color = NavColors.TextDim) }
                    list.forEach { p -> item { Choice(p, p.name.ifBlank { "Station-service" }, fuelPick == p, clock(p.atMeters),
                        price = priceText(prices, priceKey, p, lpgOnly, index)) { fuelPick = if (fuelPick == p) null else p } } }
                }
                if (wantCharge) {
                    item { Header("Recharge électrique · ${minutesText(chargeMinutes)}", Icons.Filled.EvStation, EvColor) }
                    chargers.forEach { p -> item { Choice(p, p.name.ifBlank { "Borne de recharge" }, chargePick == p, clock(p.atMeters)) { chargePick = if (chargePick == p) null else p } } }
                }
                if (wantRest) {
                    item { Header("Aire de repos · pause de ${minutesText(restMinutes)}", Icons.Filled.LocalCafe, NavColors.Success) }
                    areas.forEach { p -> item { Choice(p, p.name.ifBlank { if (p.kind == "services") "Aire de services" else "Aire de repos" }, restPick == p, clock(p.atMeters),
                        price = priceText(prices, priceKey, p, false, index)) { restPick = if (restPick == p) null else p } } }
                }
            }
        },
        confirmButton = {
            if (step == 1) {
                val any = wantFuel || wantCharge || wantRest
                TextButton(onClick = { if (any) step = 2 else onSkip() }) { Text(if (any) "Suivant" else "Démarrer sans arrêt", color = NavColors.Orange) }
            } else {
                val picks = buildList {
                    fuelPick?.let { add(StopChoice(it, fuelMinutes, if (it.hasLpg && lpgOnly) "Plein de GPL" else "Plein de carburant", "Station-service")) }
                    chargePick?.let { add(StopChoice(it, chargeMinutes, "Recharge électrique", "Borne de recharge")) }
                    restPick?.let { add(StopChoice(it, restMinutes, "Pause", "Aire de repos")) }
                }
                TextButton(onClick = { onConfirm(picks) }) {
                    Text(if (picks.isEmpty()) "Démarrer sans arrêt" else "Démarrer avec ${picks.size} arrêt${if (picks.size > 1) "s" else ""}", color = NavColors.Orange)
                }
            }
        },
        dismissButton = {
            if (step == 1) TextButton(onClick = onSkip) { Text("Pas d'arrêt", color = NavColors.Sky) }
            else TextButton(onClick = { step = 1 }) { Text("Retour", color = NavColors.Sky) }
        },
    )
}

@Composable
private fun Ask(checked: Boolean, onChange: (Boolean) -> Unit, icon: ImageVector, tint: Color, title: String, sub: String, enabled: Boolean) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(enabled = enabled) { onChange(!checked) }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked && enabled, onCheckedChange = if (enabled) onChange else null, enabled = enabled,
            colors = CheckboxDefaults.colors(checkedColor = NavColors.Orange))
        Icon(icon, null, tint = if (enabled) tint else NavColors.TextDim, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = if (enabled) NavColors.Text else NavColors.TextDim, style = MaterialTheme.typography.bodyMedium)
            Text(sub, color = NavColors.TextDim, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun Header(title: String, icon: ImageVector, tint: Color) {
    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(title, color = tint, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
    }
}

internal fun minutesText(m: Int): String = when {
    m < 60 -> "$m min"
    m % 60 == 0 -> "${m / 60} h"
    else -> "${m / 60} h ${"%02d".format(m % 60)}"
}

/**
 * Durée d'un arrêt : valeurs courantes en un toucher, ou « Autre » pour saisir le nombre de minutes voulu (1 à 600).
 */
@Composable
private fun DurationPicker(title: String, value: Int, presets: List<Int>, onChange: (Int) -> Unit) {
    var custom by remember { mutableStateOf(value !in presets) }
    var text by remember { mutableStateOf(if (value in presets) "" else value.toString()) }
    Column(Modifier.padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, color = NavColors.Text, style = MaterialTheme.typography.labelLarge)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (m in presets) FilterChip(selected = !custom && value == m, onClick = { custom = false; onChange(m) },
                label = { Text(minutesText(m)) })
            FilterChip(selected = custom, onClick = { custom = true; text.toIntOrNull()?.takeIf { it in 1..600 }?.let(onChange) },
                label = { Text("Autre") })
        }
        if (custom) Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = text,
                onValueChange = { t ->
                    text = t.filter { it.isDigit() }.take(3)
                    text.toIntOrNull()?.takeIf { it in 1..600 }?.let(onChange)
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                placeholder = { Text("ex. 25") },
                modifier = Modifier.width(110.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(if (text.toIntOrNull()?.let { it in 1..600 } == true) "minutes (${minutesText(value)})" else "minutes (1 à 600)",
                color = NavColors.TextDim, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** « Gazole 1,869 € » pour une station du trajet, si son prix est connu (pas en mode « GPL seulement », sauf voiture au GPL). */
private fun priceText(prices: Map<fr.navgps.app.core.LatLon, Double>, key: String?, p: RoutePoi, lpgOnly: Boolean,
                      index: fr.navgps.app.data.FuelPrices.PriceIndex? = null): String? {
    if (p.kind != "fuel" && 'F' !in p.services && p.kind != "lpg") return null
    if (index != null) {
        val k = if (lpgOnly) "gplc" else key
        index.priceText(p.location, p.kind == "fuel" || p.kind == "lpg", k, onlyKey = lpgOnly)?.let { return it }
    }
    key ?: return null
    if (lpgOnly && key != "gplc") return null
    val v = prices[p.location] ?: return null
    return "${fr.navgps.app.data.FuelPrices.fuelName(key)} " + "%.3f €".format(java.util.Locale.FRANCE, v)
}

/** Un lieu au choix : nom, adresse ou localité, « 115 km · vers 11h05 ». */
@Composable
private fun Choice(p: RoutePoi, title: String, selected: Boolean, clock: String, price: String? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
        .background(if (selected) NavColors.Orange.copy(alpha = 0.16f) else NavColors.Surface.copy(alpha = 0.5f))
        .clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = onClick, colors = RadioButtonDefaults.colors(selectedColor = NavColors.Orange))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, color = NavColors.Text, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false))
                EnergyBadges(p, small = true)
            }
            val place = p.place
            if (place.isNotBlank()) Text(place, color = NavColors.TextDim, style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (p.detail.isNotBlank() && p.kind == "charging") Text(p.detail, color = NavColors.TextDim, style = MaterialTheme.typography.labelSmall, maxLines = 1)
            val off = if (p.offsetMeters > 150) " · à ${fr.navgps.app.navigation.Format.distanceShort(p.offsetMeters)} de la route" else ""
            Text("${"%.0f".format(p.atMeters / 1000)} km du départ · vers $clock$off", color = NavColors.Amber, style = MaterialTheme.typography.labelMedium)
            if (price != null) Text("⛽ $price", color = NavColors.Success, style = MaterialTheme.typography.labelLarge)
        }
        Box(Modifier.size(4.dp))
    }
}

package fr.navgps.app.ui.map

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.LocalCafe
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Toll
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material3.AlertDialog
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.Wc
import androidx.compose.material.icons.filled.Deck
import androidx.compose.material.icons.filled.EvStation
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.navgps.app.navigation.Format
import fr.navgps.app.routing.RouteInfo
import fr.navgps.app.routing.RoutePoi
import fr.navgps.app.ui.theme.NavColors

/** Infos du trajet : totaux, répartition par types de routes, radars, stations, aires. */
@Composable
fun RouteInfoDialog(
    info: RouteInfo?, mainRoads: Boolean, onOpenRegions: () -> Unit, onDismiss: () -> Unit,
    dangerZones: Boolean = true, route: fr.navgps.app.routing.Route? = null,
    vehicle: fr.navgps.app.routing.Vehicle? = null, quote: fr.navgps.app.data.FuelQuote? = null,
    tollRate: Double = 0.11,
    onExport: (() -> Unit)? = null,
    /** Parkings près de la destination, et celui choisi (devenu la destination) avec la destination d'origine. */
    parkingOptions: List<fr.navgps.app.routing.ParkingSpot> = emptyList(),
    parking: fr.navgps.app.routing.ParkingSpot? = null,
    finalDestination: String? = null,
    /** Météo sur le trajet (null si l'option est coupée : [weatherOn] = false). */
    weatherOn: Boolean = false,
    weather: fr.navgps.app.routing.RouteWeather? = null,
    weatherLoading: Boolean = false,
    weatherError: String? = null,
    /** Travaux (TomTom), null si le trafic ou l'option travaux sont coupés. */
    roadworks: List<fr.navgps.app.routing.Roadwork>? = null,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = NavColors.Navy,
        title = { Text("Infos du trajet") },
        text = {
            if (info == null) {
                Text("Calcul en cours…", color = NavColors.TextDim)
                return@AlertDialog
            }
            LazyColumn(Modifier.heightIn(max = 560.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    Row {
                        Stat("Distance", Format.distanceShort(info.distanceMeters), Modifier.weight(1f))
                        Stat("Durée", Format.durationShort(info.durationMillis), Modifier.weight(1f))
                        Stat("Moyenne", "%d km/h".format((info.distanceMeters / (info.driveMillis / 1000.0).coerceAtLeast(1.0) * 3.6).toInt()), Modifier.weight(1f))
                    }
                    if (info.pauseMillis > 0) Text("Dont ${Format.durationShort(info.pauseMillis)} d'arrêts prévus · conduite ${Format.durationShort(info.driveMillis)}",
                        color = NavColors.Amber, style = MaterialTheme.typography.labelMedium)
                    if (mainRoads) Text("Calculé par les grands axes (réglage)", color = NavColors.Cyan, style = MaterialTheme.typography.labelMedium)
                }
                if (weatherOn) {
                    item { Head("Météo sur le trajet") }
                    item { WeatherSection(weather, weatherLoading, weatherError) }
                }
                if (roadworks != null) {
                    val on = roadworks.filter { it.alongMeters != null }
                    item { Head(if (on.isEmpty()) "Travaux" else "Travaux sur le trajet (${on.size})") }
                    if (on.isEmpty()) item { None("Aucun chantier signalé par TomTom sur le trajet.") }
                    on.forEach { w -> item { RoadworkRow(w) } }
                }
                if (parking != null || parkingOptions.isNotEmpty()) {
                    item { Head(if (parking != null) "Stationnement" else "Parkings près de la destination") }
                    if (parking != null && finalDestination != null) item {
                        Text("Vous vous garez au parking, puis ${Format.distanceShort(parking.walkMeters)} à pied " +
                            "(${Format.durationShort(parking.walkMillis)}) jusqu'à $finalDestination.",
                            color = NavColors.Text, style = MaterialTheme.typography.bodyMedium)
                    }
                    val list = (listOfNotNull(parking) + parkingOptions.filter { it.location != parking?.location })
                    list.forEach { p -> item { ParkingRow(p, chosen = p == parking) } }
                }
                if (info.pauses.isNotEmpty()) {
                    item { Head("Arrêts prévus (${info.pauses.size})") }
                    info.pauses.forEach { p -> item {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(p.purpose.ifBlank { "Arrêt" }, color = NavColors.Text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            Text("%.0f km · %s".format(p.atMeters / 1000, Format.durationShort(p.millis)), color = NavColors.Amber, style = MaterialTheme.typography.bodyMedium)
                        }
                    } }
                }
                item {
                    val t = info.tollMeters
                    Text(
                        when {
                            t == null -> "Péages : complétez la carte de cette région pour les connaître."
                            t < 500 -> "Sans péage"
                            else -> "Péages : ${fr.navgps.app.routing.TripFacts.tolls(info, tollRate)} (environ ${Format.distanceShort(t)} payants)"
                        },
                        color = if (t != null && t >= 500) NavColors.Amber else NavColors.TextDim, style = MaterialTheme.typography.bodyMedium,
                    )
                }
                if (info.tolls.isNotEmpty()) {
                    item { Head("Péages (${info.tolls.size})") }
                    info.tolls.forEach { t -> item { TollRow(t, tollRate, "%.0f km".format(t.atMeters / 1000)) } }
                    item {
                        Text("Prix estimés au tarif moyen de %.3f €/km (voiture, modifiable dans Réglages). Le prix réel dépend de la société d'autoroute."
                            .format(java.util.Locale.FRANCE, tollRate), color = NavColors.TextDim, style = MaterialTheme.typography.labelSmall)
                    }
                }
                if (route != null && vehicle != null && route.mode == fr.navgps.app.routing.TravelMode.CAR) {
                    val use = fr.navgps.app.routing.FuelModel.estimate(route, vehicle)
                    val price = fuelPrice(vehicle, quote)
                    item { Head("Consommation" + (if (vehicle.name.isNotBlank()) " · ${vehicle.name}" else "")) }
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("%.1f %s".format(java.util.Locale.FRANCE, use.amount, use.unit) +
                                (use.cost(price)?.let { " · %.2f €".format(java.util.Locale.FRANCE, it) } ?: "") +
                                " (%.1f %s/100 km)".format(java.util.Locale.FRANCE, use.amount * 100_000 / route.distanceMeters.coerceAtLeast(1.0), use.unit),
                                color = NavColors.Text, style = MaterialTheme.typography.titleMedium)
                            use.byType.forEach { (k, v) ->
                                Text("$k : %.1f %s".format(java.util.Locale.FRANCE, v, use.unit), color = NavColors.TextDim, style = MaterialTheme.typography.bodyMedium)
                            }
                            if (use.estimated) Text("Consommation de base estimée (catégorie, énergie, année). Indiquez la consommation officielle dans Réglages > Ma voiture pour plus de précision.",
                                color = NavColors.TextDim, style = MaterialTheme.typography.labelSmall)
                            val q = quote
                            when {
                                vehicle.energy.priceKey == null -> Text(if (price != null) "Prix du kWh saisi : %.3f €".format(java.util.Locale.FRANCE, price)
                                    else "Indiquez le prix du kWh dans Réglages > Ma voiture.", color = NavColors.TextDim, style = MaterialTheme.typography.labelSmall)
                                q?.price != null -> {
                                    val at = java.text.SimpleDateFormat("dd/MM 'à' HH'h'mm", java.util.Locale.FRANCE).format(java.util.Date(q.fetchedAt))
                                    Text("${vehicle.energy.label} : %.3f €/L. ".format(java.util.Locale.FRANCE, q.price) + q.source + " (prix du $at).",
                                        color = NavColors.TextDim, style = MaterialTheme.typography.labelSmall)
                                }
                                price != null -> Text("Prix saisi à la main : %.3f €/L (prix des stations indisponibles).".format(java.util.Locale.FRANCE, price),
                                    color = NavColors.TextDim, style = MaterialTheme.typography.labelSmall)
                                else -> Text("Prix des stations indisponible (pas de réseau ou hors de France). Vous pouvez saisir un prix dans Réglages > Ma voiture.",
                                    color = NavColors.TextDim, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                    val cheap = quote?.cheapest.orEmpty()
                    if (cheap.isNotEmpty()) {
                        item { Head("Stations les moins chères près du départ") }
                        cheap.forEach { (st, p) ->
                            item {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(listOf(st.address, st.city).filter { it.isNotBlank() }.joinToString(", "), color = NavColors.Text,
                                        style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                                    Text("%.3f €".format(java.util.Locale.FRANCE, p), color = NavColors.Success, style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                    }
                }
                if (info.shares.isNotEmpty()) {
                    item { Head("Types de routes") }
                    item {
                        // Barre empilée proportionnelle aux distances
                        Row(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(7.dp))) {
                            val tot = info.shares.sumOf { it.meters }.coerceAtLeast(1.0)
                            info.shares.forEach { s ->
                                Box(Modifier.weight((s.meters / tot).toFloat().coerceAtLeast(0.005f)).height(14.dp).background(Color(s.color)))
                            }
                        }
                    }
                    info.shares.forEach { s ->
                        item {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(12.dp).clip(CircleShape).background(Color(s.color)))
                                Spacer(Modifier.width(8.dp))
                                Text(s.label, color = NavColors.Text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                                Text("${Format.distanceShort(s.meters)} · ${Format.durationShort(s.millis)}", color = NavColors.TextDim,
                                    style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
                if (!info.hasPoiData) item {
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(NavColors.Orange.copy(alpha = 0.15f)).padding(10.dp)) {
                        Text("Radars, stations et aires : complétez d'abord la carte de cette région (Cartes hors ligne).",
                            color = NavColors.Text, style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = onOpenRegions) { Text("Ouvrir les cartes", color = NavColors.Orange) }
                    }
                } else {
                    if (dangerZones) {
                        // France : pas d'emplacement exact, seulement des zones de danger
                        val zones = route?.let { fr.navgps.app.routing.DangerZones.compute(it, info.cameras) }.orEmpty()
                        item { Head("Zones de danger (${zones.size})") }
                        if (zones.isEmpty()) item { None("Aucune zone de danger connue sur ce trajet") }
                        zones.forEach { z ->
                            item {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(30.dp).clip(CircleShape).background(NavColors.Orange.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                                        Icon(Icons.Filled.Warning, null, tint = NavColors.Orange, modifier = Modifier.size(18.dp))
                                    }
                                    Spacer(Modifier.width(10.dp))
                                    Text("Zone de danger · ${Format.distanceShort(z.endInclusive - z.start)}", color = NavColors.Text,
                                        style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                                    Text("de %.0f à %.0f km".format(z.start / 1000, z.endInclusive / 1000), color = NavColors.Amber, style = MaterialTheme.typography.labelLarge)
                                }
                            }
                        }
                    } else {
                        item { Head("Radars (${info.cameras.size})") }
                        if (info.cameras.isEmpty()) item { None("Aucun radar fixe connu sur ce trajet") }
                        info.cameras.forEach { c ->
                            item { PoiRow(Icons.Filled.CameraAlt, NavColors.Danger, c, c.name.toIntOrNull()?.let { "Contrôle à $it km/h" } ?: "Radar") }
                        }
                    }
                    item { Head("Stations-service (${info.fuel.size})") }
                    if (info.fuel.isEmpty()) item { None("Aucune station au bord de ce trajet") }
                    info.fuel.forEach { f -> item { PoiRow(Icons.Filled.LocalGasStation, NavColors.Amber, f, f.name.ifBlank { "Station-service" }) } }
                    item { Head("GPL et recharge électrique") }
                    if (!info.hasEnergyData) item {
                        None("Cette carte ne connaît pas encore le GPL et les bornes de recharge : touchez « Compléter » dans Cartes hors ligne.")
                    } else {
                        item {
                            val lpg = info.lpgOnRoute.size; val ev = info.chargingOnRoute.size
                            Text(
                                (if (lpg == 0) "Aucune station GPL sur le trajet" else "$lpg station${if (lpg > 1) "s" else ""} GPL sur le trajet") + "\n" +
                                    (if (ev == 0) "Aucune recharge électrique sur le trajet" else "$ev point${if (ev > 1) "s" else ""} de recharge sur le trajet"),
                                color = NavColors.Text, style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                        if (info.charging.isNotEmpty()) item { Head("Bornes de recharge (${info.charging.size})") }
                        info.charging.forEach { c -> item { PoiRow(Icons.Filled.EvStation, EvColor, c, c.name.ifBlank { "Borne de recharge" }, c.detail) } }
                        if (info.nearbyLpg.isNotEmpty()) item { Head("GPL à proximité, hors trajet (${info.nearbyLpg.size})") }
                        info.nearbyLpg.forEach { n -> item { NearbyRow(n) } }
                        if (info.nearbyCharging.isNotEmpty()) item { Head("Recharge à proximité, hors trajet (${info.nearbyCharging.size})") }
                        info.nearbyCharging.forEach { n -> item { NearbyRow(n) } }
                        if (info.nearbyLpg.isNotEmpty() || info.nearbyCharging.isNotEmpty()) item {
                            Text("Le carnet de route donne le chemin détaillé pour rejoindre ces stations.", color = NavColors.TextDim,
                                style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    item { Head("Aires (${info.areas.size})") }
                    if (info.areas.isEmpty()) item { None("Aucune aire sur ce trajet") }
                    info.areas.forEach { a ->
                        item {
                            PoiRow(Icons.Filled.LocalCafe, NavColors.Success, a,
                                a.name.ifBlank { if (a.kind == "services") "Aire de service" else "Aire de repos" } +
                                    if (a.kind == "services") " (services)" else " (repos)")
                        }
                    }
                    item {
                        Text("Données OpenStreetMap : elles peuvent être incomplètes.", color = NavColors.TextDim, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fermer", color = NavColors.Cyan) } },
        dismissButton = onExport?.let { ex -> {
            TextButton(onClick = ex, enabled = info != null) {
                Icon(Icons.Filled.IosShare, null, tint = NavColors.Orange, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Carnet de route", color = NavColors.Orange)
            }
        } },
    )
}

/** Une barrière de péage : nom, autoroute, ville, prix estimé et position (km). */
@Composable
fun TollRow(t: fr.navgps.app.routing.TollStop, rate: Double, where: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(30.dp).clip(CircleShape).background(NavColors.Amber.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Toll, null, tint = NavColors.Amber, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(fr.navgps.app.routing.TripFacts.tollTitle(t), color = NavColors.Text, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
            Text(fr.navgps.app.routing.TripFacts.tollSubtitle(t, rate), color = NavColors.TextDim, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
        Text(where, color = NavColors.Amber, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(label, color = NavColors.TextDim, style = MaterialTheme.typography.labelSmall)
        Text(value, color = NavColors.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun Head(t: String) = Text(t, color = NavColors.Cyan, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 4.dp))

@Composable
private fun None(t: String) = Text(t, color = NavColors.TextDim, style = MaterialTheme.typography.bodyMedium)

@Composable
private fun PoiRow(icon: ImageVector, tint: Color, p: RoutePoi, title: String, subtitle: String = "") {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(30.dp).clip(CircleShape).background(tint.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = NavColors.Text, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // Localité (et adresse) de la station, de l'aire ou de la borne
            val sub = listOf(subtitle, p.place).filter { it.isNotBlank() }.distinct().joinToString(" · ")
            if (sub.isNotBlank()) Text(sub, color = NavColors.TextDim, style = MaterialTheme.typography.labelMedium,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        EnergyBadges(p, small = true)
        Spacer(Modifier.width(6.dp))
        Text("${"%.0f".format(p.atMeters / 1000)} km", color = NavColors.Amber, style = MaterialTheme.typography.labelLarge)
    }
}

/** Station ou borne hors trajet : où quitter la route et à quelle distance elle se trouve. */
@Composable
private fun NearbyRow(n: RoutePoi) {
    val title = n.name.ifBlank { if (n.kind == "charging") "Borne de recharge" else "Station-service" }
    val sub = buildString {
        append("à ").append(Format.distanceShort(n.offsetMeters)).append(" de la route")
        if (n.place.isNotBlank()) append(", ").append(n.place)
        if (n.detail.isNotBlank()) append(" · ").append(n.detail)
    }
    PoiRow(if (n.kind == "charging") Icons.Filled.EvStation else Icons.Filled.LocalGasStation,
        if (n.kind == "charging") EvColor else NavColors.Amber, n, title, sub)
}

val EvColor = Color(0xFF0EA5E9)
val LpgColor = Color(0xFF0D9488)

/** Sigle « GPL » et symbole de recharge électrique, si la station en est pourvue. */
@Composable
fun EnergyBadges(p: RoutePoi, small: Boolean = false) {
    val h = if (small) 20.dp else 24.dp
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (p.hasLpg) Box(Modifier.padding(start = 3.dp).height(h).clip(RoundedCornerShape(6.dp)).background(LpgColor)
            .padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
            Text("GPL", color = Color.White, fontSize = if (small) 10.sp else 11.sp, fontWeight = FontWeight.Bold)
        }
        if (p.hasCharging && p.kind != "charging") Box(Modifier.padding(start = 3.dp).size(h).clip(RoundedCornerShape(6.dp)).background(EvColor),
            contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.EvStation, "Recharge électrique", tint = Color.White, modifier = Modifier.size(if (small) 14.dp else 17.dp))
        }
    }
}

/** Résumé de fin de trajet. */
@Composable
fun TripSummaryContent(s: TripSummary) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row {
            Stat("Distance", Format.distanceShort(s.distanceMeters), Modifier.weight(1f))
            Stat("Durée", Format.durationShort(s.durationMs), Modifier.weight(1f))
        }
        Row {
            Stat("Vitesse moyenne", "%.0f km/h".format(s.avgKmh), Modifier.weight(1f))
            Stat("Vitesse max.", "${s.maxKmh} km/h", Modifier.weight(1f))
        }
        Row {
            Stat("En mouvement", Format.durationShort(s.movingMs), Modifier.weight(1f))
            Stat("Moy. en mouvement", "%.0f km/h".format(s.avgMovingKmh), Modifier.weight(1f))
        }
        if (s.overSpeedAlerts > 0) Text("Dépassements de vitesse signalés : ${s.overSpeedAlerts}", color = NavColors.Orange,
            style = MaterialTheme.typography.bodyMedium)
        if (s.simulated) Text("Trajet simulé", color = NavColors.TextDim, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
fun TripSummaryDialog(s: TripSummary, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = NavColors.Navy,
        title = { Text(if (s.arrived) "Trajet terminé" else "Trajet interrompu") },
        text = { TripSummaryContent(s) },
        confirmButton = { TextButton(onClick = onDismiss) { Text("OK", color = NavColors.Cyan) } },
    )
}

/** Panneau de limitation de vitesse (cercle rouge). */
@Composable
fun SpeedLimitSign(limit: Int, modifier: Modifier = Modifier) {
    Box(
        modifier.size(70.dp).clip(CircleShape).background(Color.White).border(7.dp, Color(0xFFD7261E), CircleShape),
        contentAlignment = Alignment.Center,
    ) { Text("$limit", color = Color.Black, fontSize = if (limit >= 100) 24.sp else 29.sp, fontWeight = FontWeight.Black) }
}

/** Zone de danger (France) sous le bandeau. */
@Composable
fun DangerZoneChip(remaining: Double) {
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(Color(0xFFE8710A)).border(2.dp, Color.White, RoundedCornerShape(50))
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Warning, null, tint = Color.White, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(8.dp))
        Text("Zone de danger · encore ${Format.distanceShort(remaining)}", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 19.sp)
    }
}

/** Alerte radar sous le bandeau. */
@Composable
fun CameraChip(meters: Double) {
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(Color(0xFFD7261E)).padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.CameraAlt, null, tint = Color.White, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(8.dp))
        Text("Radar · ${Format.distanceShort(meters)}", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 19.sp)
    }
}


/** Prix retenu : prix des stations proches du départ, sinon prix saisi à la main. */
fun fuelPrice(vehicle: fr.navgps.app.routing.Vehicle?, quote: fr.navgps.app.data.FuelQuote?): Double? =
    if (vehicle == null) null else (if (vehicle.energy.priceKey != null) quote?.price else null) ?: vehicle.manualPrice

/** « 6,1 L · 11,20 € » pour un itinéraire, null sans voiture renseignée. */
fun fuelSummary(route: fr.navgps.app.routing.Route, vehicle: fr.navgps.app.routing.Vehicle?, quote: fr.navgps.app.data.FuelQuote?): String? {
    if (vehicle == null || route.mode != fr.navgps.app.routing.TravelMode.CAR) return null
    val use = fr.navgps.app.routing.FuelModel.estimate(route, vehicle)
    val amount = "%.1f %s".format(java.util.Locale.FRANCE, use.amount, use.unit)
    val cost = use.cost(fuelPrice(vehicle, quote))?.let { " · %.2f €".format(java.util.Locale.FRANCE, it) } ?: ""
    return amount + cost
}


/** Aire ou station à venir : distance et durée depuis la position actuelle. */
data class UpcomingStop(val poi: fr.navgps.app.routing.RoutePoi, val meters: Double, val millis: Long)

/** Les 3 prochaines aires (services, repos), stations-service ou bornes de recharge seules sur l'itinéraire. */
fun upcomingStops(route: fr.navgps.app.routing.Route?, info: RouteInfo?, along: Double): List<UpcomingStop> {
    if (route == null || info == null) return emptyList()
    return (info.areas + info.fuel + info.charging).filter { it.atMeters > along + 30 }.sortedBy { it.atMeters }.take(3).map { p ->
        UpcomingStop(p, p.atMeters - along, timeAt(route, p.atMeters) - timeAt(route, along))
    }
}

/** Temps de parcours depuis le départ jusqu'à [meters] (durées des tronçons de l'itinéraire). */
fun timeAt(route: fr.navgps.app.routing.Route, meters: Double): Long {
    val c = route.cumulative
    if (route.times.isEmpty() || c.isEmpty()) return (route.driveMillis * (meters / route.distanceMeters.coerceAtLeast(1.0))).toLong()
    var t = 0L
    for (s in route.times) {
        val a = c[s.first.coerceIn(0, c.size - 1)]; val b = c[s.last.coerceIn(0, c.size - 1)]
        val ms = s.value.toLongOrNull() ?: 0L
        if (meters >= b) t += ms
        else { if (meters > a && b > a) t += (ms * (meters - a) / (b - a)).toLong(); break }
    }
    return t
}

@Composable
fun UpcomingStopsPanel(stops: List<UpcomingStop>, collapsed: Boolean,
    prices: Map<fr.navgps.app.core.LatLon, Double> = emptyMap(), priceKey: String? = null,
    index: fr.navgps.app.data.FuelPrices.PriceIndex? = null, onToggle: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier.clip(shape).background(NavColors.Glass).border(1.dp, NavColors.GlassBorder, shape)
            .clickable(onClick = onToggle).padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.LocalGasStation, null, tint = NavColors.Amber, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(4.dp))
            if (collapsed) Text("${stops.size} · ${Format.distanceShort(stops.first().meters)}", color = NavColors.Text,
                style = MaterialTheme.typography.labelLarge)
            else Text("Prochaines aires", color = NavColors.TextDim, style = MaterialTheme.typography.labelMedium)
            Icon(if (collapsed) Icons.Filled.ChevronLeft else Icons.Filled.ChevronRight,
                if (collapsed) "Déplier" else "Replier", tint = NavColors.Cyan, modifier = Modifier.size(22.dp))
        }
        if (!collapsed) stops.forEach { s ->
            val p = s.poi
            val sellsFuel = p.kind == "fuel" || 'F' in p.services
            val price = if (!sellsFuel) null else
                index?.priceText(p.location, p.kind == "fuel", priceKey)
                    ?: priceKey?.let { k -> prices[p.location]?.let { "${fr.navgps.app.data.FuelPrices.fuelName(k)} " + "%.3f €".format(java.util.Locale.FRANCE, it) } }
                    ?: if (index == null) "Prix : fichier des prix pas encore chargé" else null
            StopRow(s, price)
        }
    }
}

@Composable
private fun StopRow(s: UpcomingStop, price: String? = null) {
    val p = s.poi
    val title = p.name.ifBlank {
        when (p.kind) { "services" -> "Aire de services"; "rest_area" -> "Aire de repos"; "charging" -> "Borne de recharge"; else -> "Station-service" }
    }
    Column(Modifier.width(190.dp)) {
        Text(title, color = NavColors.Text, style = MaterialTheme.typography.bodyMedium, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
            maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${Format.distanceShort(s.meters)} · ${Format.durationShort(s.millis)}", color = NavColors.Cyan, style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.weight(1f))
            val icons = buildList {
                if ('F' in p.services) add(Icons.Filled.LocalGasStation to Color(0xFFFF9F43))
                if (p.kind == "charging") add(Icons.Filled.EvStation to EvColor)
                if ('R' in p.services) add(Icons.Filled.Restaurant to Color(0xFFE5484D))
                if ('T' in p.services) add(Icons.Filled.Wc to Color(0xFF2E9BFF))
                if ('P' in p.services) add(Icons.Filled.Deck to Color(0xFF34D399))
            }
            EnergyBadges(p)
            icons.forEach { (ic, col) ->
                Box(Modifier.padding(start = 3.dp).size(24.dp).clip(RoundedCornerShape(6.dp)).background(col), contentAlignment = Alignment.Center) {
                    Icon(ic, null, tint = Color.White, modifier = Modifier.size(17.dp))
                }
            }
        }
        if (price != null) Text(price, color = NavColors.Success, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

/** Péage à venir : distance et durée depuis la position actuelle. */
data class UpcomingToll(val toll: fr.navgps.app.routing.TollStop, val meters: Double, val millis: Long)

fun upcomingTolls(route: fr.navgps.app.routing.Route?, info: RouteInfo?, along: Double): List<UpcomingToll> {
    if (route == null || info == null) return emptyList()
    return info.tolls.filter { it.atMeters > along + 20 }.take(3).map { t ->
        UpcomingToll(t, t.atMeters - along, timeAt(route, t.atMeters) - timeAt(route, along))
    }
}

/** Zone de danger (France) ou radar (étranger) à venir. [inside] : on est déjà dans la zone. */
data class UpcomingDanger(val label: String, val meters: Double, val lengthMeters: Double, val inside: Boolean)

fun upcomingDangers(route: fr.navgps.app.routing.Route?, info: RouteInfo?, along: Double, dangerZones: Boolean): List<UpcomingDanger> {
    if (route == null || info == null || !info.hasPoiData) return emptyList()
    return if (dangerZones) {
        fr.navgps.app.routing.DangerZones.compute(route, info.cameras).filter { it.endInclusive > along }.take(3).map { z ->
            val inside = along >= z.start
            UpcomingDanger("Zone de danger", if (inside) z.endInclusive - along else z.start - along, z.endInclusive - z.start, inside)
        }
    } else {
        info.cameras.filter { it.atMeters > along + 10 }.take(3).map { c ->
            UpcomingDanger(c.name.toIntOrNull()?.let { "Radar · $it km/h" } ?: "Radar", c.atMeters - along, 0.0, false)
        }
    }
}

/** Panneau repliable des prochains péages (à droite, comme celui des aires). */
@Composable
fun UpcomingTollsPanel(tolls: List<UpcomingToll>, rate: Double, collapsed: Boolean, onToggle: () -> Unit) {
    SidePanel(Icons.Filled.Toll, NavColors.Amber, "Prochains péages",
        "${tolls.size} · ${Format.distanceShort(tolls.first().meters)}", collapsed, onToggle) {
        tolls.forEach { u ->
            Column(Modifier.width(190.dp)) {
                Text(fr.navgps.app.routing.TripFacts.tollTitle(u.toll), color = NavColors.Text, style = MaterialTheme.typography.bodyMedium,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Text(fr.navgps.app.routing.TripFacts.tollSubtitle(u.toll, rate), color = NavColors.Amber, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                Text("${Format.distanceShort(u.meters)} · ${Format.durationShort(u.millis)}", color = NavColors.Cyan, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/** Panneau repliable des zones de danger (France) ou des radars (étranger). */
@Composable
fun UpcomingDangersPanel(items: List<UpcomingDanger>, dangerZones: Boolean, collapsed: Boolean, onToggle: () -> Unit) {
    val first = items.first()
    SidePanel(if (dangerZones) Icons.Filled.Warning else Icons.Filled.CameraAlt, if (dangerZones) NavColors.Orange else NavColors.Danger,
        if (dangerZones) "Zones de danger" else "Prochains radars",
        if (first.inside) "dans la zone" else "${items.size} · ${Format.distanceShort(first.meters)}", collapsed, onToggle) {
        items.forEach { d ->
            Column(Modifier.width(190.dp)) {
                Text(d.label + if (d.lengthMeters > 0) " · ${Format.distanceShort(d.lengthMeters)}" else "", color = NavColors.Text,
                    style = MaterialTheme.typography.bodyMedium, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, maxLines = 1)
                Text(if (d.inside) "Vous y êtes · encore ${Format.distanceShort(d.meters)}" else "dans ${Format.distanceShort(d.meters)}",
                    color = if (d.inside) NavColors.Orange else NavColors.Cyan, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
private fun SidePanel(icon: ImageVector, tint: Color, title: String, collapsedText: String, collapsed: Boolean, onToggle: () -> Unit,
                      content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier.clip(shape).background(NavColors.Glass).border(1.dp, NavColors.GlassBorder, shape)
            .clickable(onClick = onToggle).padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(4.dp))
            if (collapsed) Text(collapsedText, color = NavColors.Text, style = MaterialTheme.typography.labelLarge)
            else Text(title, color = NavColors.TextDim, style = MaterialTheme.typography.labelMedium)
            Icon(if (collapsed) Icons.Filled.ChevronLeft else Icons.Filled.ChevronRight,
                if (collapsed) "Déplier" else "Replier", tint = NavColors.Cyan, modifier = Modifier.size(22.dp))
        }
        if (!collapsed) content()
    }
}

/** Export du carnet de route en PDF, puis Ouvrir / Partager. */
@Composable
fun RoadbookExportDialog(
    exporting: Boolean, exported: fr.navgps.app.roadbook.ExportedFile?, error: String?,
    onExport: () -> Unit, onDismiss: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = NavColors.Navy,
        title = { Text("Carnet de route (PDF)") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when {
                    exporting -> Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = NavColors.Cyan)
                        Spacer(Modifier.width(10.dp))
                        Text("Création du carnet…", color = NavColors.Text)
                    }
                    exported != null -> {
                        Text(exported.name, color = NavColors.Text, style = MaterialTheme.typography.titleSmall)
                        Text(if (exported.savedToDownloads) "Enregistré dans Téléchargements › NavGPSPro." else "Fichier prêt : ouvrez-le ou partagez-le pour le garder.",
                            color = NavColors.TextDim, style = MaterialTheme.typography.bodyMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            GradientButton("Ouvrir", Icons.Filled.MenuBook, onClick = {
                                runCatching { context.startActivity(fr.navgps.app.roadbook.RoadbookExport.openIntent(exported)) }
                            }, modifier = Modifier.weight(1f))
                            GradientButton("Partager", Icons.Filled.IosShare, onClick = {
                                runCatching { context.startActivity(fr.navgps.app.roadbook.RoadbookExport.shareIntent(exported)) }
                            }, modifier = Modifier.weight(1f), warm = true)
                        }
                    }
                    else -> {
                        Text("Toutes les consignes avec les limitations de vitesse, les aires, les péages et les " +
                            "zones de danger, en couleurs et en gros caractères pour une lecture en route.",
                            color = NavColors.TextDim, style = MaterialTheme.typography.bodyMedium)
                        error?.let { Text(it, color = NavColors.Danger, style = MaterialTheme.typography.bodySmall) }
                        GradientButton("Créer le PDF", Icons.Filled.PictureAsPdf, onClick = onExport, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fermer", color = NavColors.Cyan) } },
    )
}

/** Heure « 14 h 20 » (heure du téléphone). */
fun clockShort(ms: Long): String = java.text.SimpleDateFormat("H 'h' mm", java.util.Locale.FRANCE).format(java.util.Date(ms))

/** Couleur d'une météo défavorable : rouge pour la plus dangereuse, ambre sinon. */
fun weatherColor(k: fr.navgps.app.routing.WeatherKind): Color = when (k) {
    fr.navgps.app.routing.WeatherKind.STORM, fr.navgps.app.routing.WeatherKind.SNOW, fr.navgps.app.routing.WeatherKind.ICE,
    fr.navgps.app.routing.WeatherKind.FOG -> NavColors.Danger
    else -> NavColors.Amber
}

@Composable
private fun WeatherSection(w: fr.navgps.app.routing.RouteWeather?, loading: Boolean, error: String?) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        when {
            w == null && loading -> None("Prévisions en cours…")
            w == null -> None(error ?: "Prévisions indisponibles (Internet nécessaire).")
            else -> {
                Text(w.summary, color = if (w.zones.isEmpty()) NavColors.Success else NavColors.Amber,
                    style = MaterialTheme.typography.bodyLarge, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                val lo = w.minTemp; val hi = w.maxTemp
                if (lo != null && hi != null) Text("Températures prévues sur le trajet : %.0f à %.0f °C".format(java.util.Locale.FRANCE, lo, hi),
                    color = NavColors.TextDim, style = MaterialTheme.typography.bodyMedium)
                w.zones.forEach { z ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(10.dp).clip(RoundedCornerShape(5.dp)).background(weatherColor(z.kind)))
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(z.kind.label, color = weatherColor(z.kind), style = MaterialTheme.typography.bodyLarge,
                                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                            Text("km %.0f à %.0f · vers %s".format(java.util.Locale.FRANCE, z.startMeters / 1000, z.endMeters / 1000, clockShort(z.passAt)) +
                                (if (z.detail.isNotBlank()) " · ${z.detail}" else ""),
                                color = NavColors.Text, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                Text("Prévisions Open-Meteo à l'heure de passage prévue, mises à jour à ${clockShort(w.fetchedAt)}.",
                    color = NavColors.TextDim, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun RoadworkRow(w: fr.navgps.app.routing.Roadwork) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        RoadworksSign(Modifier.size(26.dp))
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(w.description, color = NavColors.Text, style = MaterialTheme.typography.bodyMedium)
            if (w.road.isNotBlank()) Text(w.road, color = NavColors.TextDim, style = MaterialTheme.typography.labelMedium)
        }
        w.alongMeters?.let { Text("%.0f km".format(it / 1000), color = NavColors.Amber, style = MaterialTheme.typography.bodyMedium) }
    }
}

/** Panneau travaux jaune et noir (le même que sur la carte). */
@Composable
fun RoadworksSign(modifier: Modifier = Modifier) {
    androidx.compose.foundation.Canvas(modifier) { fr.navgps.app.map.RoadworksIcon.draw(drawContext.canvas.nativeCanvas, size.width, size.height) }
}

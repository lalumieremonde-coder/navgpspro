package fr.navgps.app.ui.map

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Slideshow
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.navgps.app.navigation.Format
import fr.navgps.app.navigation.NavProgress
import fr.navgps.app.routing.ManeuverType
import fr.navgps.app.routing.Route
import fr.navgps.app.ui.components.GlassPanel
import fr.navgps.app.ui.components.icon
import fr.navgps.app.ui.theme.NavColors
import java.time.LocalTime

/** Verbe court d'une manœuvre, pour le bandeau simplifié. */
private fun shortAction(t: ManeuverType, exit: Int, ref: String? = null): String = when (t) {
    ManeuverType.DEPART -> "Partez"
    ManeuverType.LEFT -> "Tournez à gauche"
    ManeuverType.RIGHT -> "Tournez à droite"
    ManeuverType.SLIGHT_LEFT -> "Légèrement à gauche"
    ManeuverType.SLIGHT_RIGHT -> "Légèrement à droite"
    ManeuverType.SHARP_LEFT -> "Tournez franchement à gauche"
    ManeuverType.SHARP_RIGHT -> "Tournez franchement à droite"
    ManeuverType.KEEP_LEFT -> "Restez à gauche"
    ManeuverType.KEEP_RIGHT -> "Restez à droite"
    ManeuverType.EXIT_LEFT -> "Sortie${ref?.let { " $it" } ?: ""} à gauche"
    ManeuverType.EXIT_RIGHT -> "Sortie${ref?.let { " $it" } ?: ""}"
    ManeuverType.UTURN -> "Faites demi-tour"
    ManeuverType.ROUNDABOUT -> if (exit > 0) "Au rond-point, ${exit}e sortie" else "Au rond-point"
    ManeuverType.LEAVE_ROUNDABOUT -> "Sortez du rond-point"
    ManeuverType.ARRIVE -> "Arrivée"
    ManeuverType.VIA -> "Étape"
    else -> "Continuez"
}

private val NavGreen = Color(0xFF0F7A4F)
private val NavGreenDark = Color(0xFF0A5C3B)
private val NavLanes = Color(0xFF0C6A45)

/**
 * Bandeau d'indications simplifiées en haut de l'écran, à la manière de Google Maps :
 * grande flèche, distance, rue, et en dessous la manœuvre suivante (« Puis »).
 */
@Composable
fun ManeuverBanner(nav: NavProgress, rerouting: Boolean) {
    val next = nav.nextManeuver
    val shape = RoundedCornerShape(22.dp)
    Column(Modifier.fillMaxWidth().shadow(14.dp, shape).clip(shape)) {
        Box(Modifier.fillMaxWidth().background(NavGreen).padding(horizontal = 16.dp, vertical = 14.dp)) {
            if (rerouting) {
                ReroutingRow()
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AnimatedContent(
                        targetState = next?.type ?: ManeuverType.CONTINUE,
                        transitionSpec = { (scaleIn() + fadeIn()) togetherWith fadeOut() }, label = "icon",
                    ) { type ->
                        Box(Modifier.size(78.dp), contentAlignment = Alignment.Center) {
                            val angle = next?.turnAngle
                            if (type == ManeuverType.ROUNDABOUT && angle != null) fr.navgps.app.ui.components.RoundaboutIcon(angle, Modifier.size(74.dp))
                            else Icon(type.icon(), null, tint = Color.White, modifier = Modifier.size(74.dp))
                            if (type == ManeuverType.ROUNDABOUT && (next?.exitNumber ?: 0) > 0) {
                                Text("${next!!.exitNumber}", color = Color.White, fontWeight = FontWeight.Black, fontSize = 22.sp,
                                    modifier = Modifier.align(Alignment.BottomEnd))
                            }
                        }
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(Format.distanceShort(nav.distanceToNextManeuver), color = Color.White,
                            fontSize = 42.sp, fontWeight = FontWeight.Bold, lineHeight = 44.sp)
                        // Une sortie s'affiche en grand (« Sortie 19 ») : le panneau en dessous donne la direction
                        val street = next?.streetName?.ifBlank { null }
                            ?.takeUnless { next.type == ManeuverType.EXIT_LEFT || next.type == ManeuverType.EXIT_RIGHT }
                        Text(
                            street ?: shortAction(next?.type ?: ManeuverType.CONTINUE, next?.exitNumber ?: 0, next?.exitRef),
                            color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.SemiBold, lineHeight = 31.sp,
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                        if (street != null) Text(
                            shortAction(next.type, next.exitNumber, next.exitRef), color = Color.White.copy(alpha = 0.9f),
                            fontSize = 19.sp, lineHeight = 22.sp, maxLines = 1,
                        )
                        // Direction du panneau (« A61 · Toulouse »), façon panneau routier
                        next?.destination?.let { d ->
                            Text(
                                "➜ $d", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, lineHeight = 24.sp, maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 4.dp).clip(RoundedCornerShape(6.dp))
                                    .background(Color(0xFF1F4FA8)).border(1.dp, Color.White.copy(alpha = 0.8f), RoundedCornerShape(6.dp))
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
            }
        }
        // Schéma des voies à l'approche du carrefour
        val lanes = next?.lanes
        if (!rerouting && lanes != null && nav.distanceToNextManeuver < 2_000) {
            Box(Modifier.fillMaxWidth().background(NavLanes).padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                fr.navgps.app.ui.components.LanesRow(lanes)
            }
        } else if (!rerouting && nav.laneAdvice != null) {
            // Route à plusieurs voies sans schéma : voie à prendre par anticipation
            val left = nav.laneAdvice == "gauche"
            Box(Modifier.fillMaxWidth().background(NavLanes).padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                Text(if (left) "◀  Voie de gauche" else "Voie de droite  ▶", color = Color.White,
                    fontSize = 22.sp, fontWeight = FontWeight.Bold, lineHeight = 26.sp)
            }
        }
        nav.thenManeuver?.takeIf { !rerouting }?.let { then ->
            Row(
                Modifier.fillMaxWidth().background(NavGreenDark).padding(horizontal = 18.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // « Puis 30 m » : distance entre la prochaine manœuvre et la suivante
                val gap = next?.let { (then.atMeters - it.atMeters).coerceAtLeast(0.0) }
                Text(if (gap != null) "Puis ${Format.distanceShort(gap)}" else "Puis", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(8.dp))
                val ta = then.turnAngle
                if (then.type == ManeuverType.ROUNDABOUT && ta != null) fr.navgps.app.ui.components.RoundaboutIcon(ta, Modifier.size(32.dp))
                else Icon(then.type.icon(), null, tint = Color.White, modifier = Modifier.size(32.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    then.streetName.ifBlank { shortAction(then.type, then.exitNumber, then.exitRef) },
                    color = Color.White, fontSize = 19.sp, lineHeight = 22.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ReroutingRow() {
    val t = rememberInfiniteTransition(label = "reroute")
    val angle by t.animateFloat(0f, 360f, infiniteRepeatable(tween(1000)), label = "angle")
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.Sync, null, tint = NavColors.Orange, modifier = Modifier.size(40.dp).rotate(angle))
        Spacer(Modifier.width(14.dp))
        Text("Recalcul de l'itinéraire…", color = Color.White, style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
fun StartingBanner() {
    GlassPanel(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PulseDot()
            Spacer(Modifier.width(12.dp))
            Text("Recherche du signal GPS…", style = MaterialTheme.typography.titleMedium)
        }
    }
}

/**
 * Barre basse compacte (une seule hauteur de ligne, comme Maps) : heure d'arrivée,
 * restant, parcouru, arrêt. Elle laisse la voiture bien visible au-dessus.
 */
@Composable
fun NavigationBottomBar(
    nav: NavProgress?, route: Route?, simulating: Boolean,
    travelledM: Double, elapsedMs: Long, onStop: () -> Unit,
) {
    val remainingMs = nav?.remainingMillis ?: route?.durationMillis ?: 0L
    val remainingM = nav?.remainingMeters ?: route?.distanceMeters ?: 0.0
    val arrival = LocalTime.now().plusSeconds(remainingMs / 1000)
    GlassPanel(Modifier.fillMaxWidth(), padding = 10.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(start = 6.dp)) {
                Text("%02d:%02d".format(arrival.hour, arrival.minute), color = NavColors.Success,
                    fontSize = 34.sp, fontWeight = FontWeight.Bold, lineHeight = 36.sp)
                Text(if (simulating) "simulation" else "arrivée", color = if (simulating) NavColors.Orange else NavColors.TextDim,
                    fontSize = 14.sp, lineHeight = 16.sp)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text("${Format.durationShort(remainingMs)} · ${Format.distanceShort(remainingM)}",
                    color = NavColors.Text, fontSize = 25.sp, fontWeight = FontWeight.Bold, lineHeight = 28.sp, maxLines = 1)
                Text("Parcouru ${Format.distanceShort(travelledM)} · ${Format.durationShort(elapsedMs)}",
                    color = NavColors.TextDim, fontSize = 16.sp, lineHeight = 19.sp, maxLines = 1)
            }
            Box(
                Modifier.size(54.dp).clip(CircleShape).background(NavColors.Danger.copy(alpha = 0.9f)).clickable(onClick = onStop),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.Close, "Arrêter", tint = Color.White, modifier = Modifier.size(30.dp)) }
        }
    }
}

/** Bouton rond (à droite) qui ouvre/ferme les commandes de simulation ; affiche la vitesse ×N. */
@Composable
fun SimFab(factor: Float, open: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(54.dp).shadow(14.dp, CircleShape, spotColor = NavColors.Orange).clip(CircleShape)
            .background(if (open) NavColors.Orange else NavColors.Night.copy(alpha = 0.92f))
            .border(2.dp, NavColors.Orange, CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Filled.Slideshow, "Commandes de simulation", tint = Color.White, modifier = Modifier.size(20.dp))
            Text("×${factor.toInt()}", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, lineHeight = 12.sp)
        }
    }
}

/** Commandes de simulation : vitesse ×1 à ×20, début, recul, pause/lecture, avance, arrêt. */
@Composable
fun SimControls(
    factor: Float, paused: Boolean,
    onFactor: (Float) -> Unit, onRestart: () -> Unit, onRewind: () -> Unit,
    onPlayPause: () -> Unit, onForward: () -> Unit, onStop: () -> Unit,
    onTestOffRoute: () -> Unit = {},
) {
    GlassPanel(Modifier.fillMaxWidth(), padding = 12.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Vitesse", color = NavColors.TextDim, style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.width(8.dp))
                Slider(
                    value = factor, onValueChange = { onFactor(Math.round(it).toFloat()) },
                    valueRange = 1f..20f, steps = 18, modifier = Modifier.weight(1f).height(32.dp),
                    colors = SliderDefaults.colors(thumbColor = NavColors.Orange, activeTrackColor = NavColors.Orange),
                )
                Spacer(Modifier.width(8.dp))
                Text("×${factor.toInt()}", color = NavColors.Orange, fontWeight = FontWeight.Bold, fontSize = 18.sp,
                    modifier = Modifier.width(44.dp))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                SimButton(Icons.Filled.Replay, "Recommencer au début", onRestart)
                SimButton(Icons.Filled.FastRewind, "Reculer", onRewind)
                SimButton(if (paused) Icons.Filled.PlayArrow else Icons.Filled.Pause, if (paused) "Reprendre" else "Pause", onPlayPause, main = true)
                SimButton(Icons.Filled.FastForward, "Avancer", onForward)
                SimButton(Icons.Filled.Stop, "Arrêter la simulation", onStop, danger = true)
            }
            androidx.compose.material3.TextButton(onClick = onTestOffRoute, modifier = Modifier.fillMaxWidth()) {
                Text("Tester une erreur de route", color = NavColors.Orange)
            }
        }
    }
}

@Composable
private fun SimButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit, main: Boolean = false, danger: Boolean = false) {
    val bg = when { danger -> NavColors.Danger.copy(alpha = 0.85f); main -> NavColors.Orange; else -> NavColors.SurfaceHigh }
    Box(
        Modifier.size(if (main) 54.dp else 46.dp).clip(CircleShape).background(bg).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, tint = Color.White, modifier = Modifier.size(if (main) 30.dp else 24.dp)) }
}

@Composable
fun SpeedBubble(kmh: Int, modifier: Modifier = Modifier, over: Boolean = false) {
    Box(
        modifier.size(88.dp).shadow(16.dp, CircleShape, spotColor = if (over) NavColors.Danger else NavColors.Cyan).clip(CircleShape)
            .background(if (over) Brush.radialGradient(listOf(Color(0xFFE5484D), Color(0xFF8E1B1F))) else Brush.radialGradient(listOf(NavColors.SurfaceHigh, NavColors.Night)))
            .border(3.dp, if (over) Brush.horizontalGradient(listOf(Color.White, Color.White)) else NavColors.accentGradient, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("$kmh", color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Bold, lineHeight = 34.sp)
            Text("km/h", color = NavColors.TextDim, fontSize = 13.sp)
        }
    }
}

@Composable
fun ArrivedOverlay(name: String, onClose: () -> Unit, summary: TripSummary? = null) {
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
        GlassPanel(Modifier.padding(32.dp), padding = 26.dp) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(76.dp).clip(CircleShape).background(NavColors.warmGradient), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Flag, null, tint = Color.White, modifier = Modifier.size(42.dp))
                }
                Text("Vous êtes arrivé", style = MaterialTheme.typography.headlineSmall)
                if (name.isNotBlank()) Text(name, color = NavColors.TextDim)
                summary?.let { TripSummaryContent(it) }
                GradientButton("Terminer", Icons.Filled.Close, onClick = onClose, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}


/**
 * Erreur de route : deux grandes étiquettes, toujours dans le même ordre.
 * 1 = revenir à l'itinéraire, 2 = nouvel itinéraire, avec durée, distance et heure d'arrivée.
 */
@Composable
fun OffRoutePanel(choice: OffRouteChoice, now: Long, onChoose: (Int) -> Unit) {
    val left = ((OffRouteChoice.AUTO_MS - (now - choice.shownAt)) / 1000).coerceAtLeast(0)
    val fasterIdx = if (choice.fresh.durationMillis < choice.back.durationMillis) 1 else 0
    GlassPanel(Modifier.fillMaxWidth(), padding = 12.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(when {
                choice.reorient -> "Vous suivez un autre chemin ?"
                choice.test -> "Test : vous avez quitté l'itinéraire"
                else -> "Vous avez quitté l'itinéraire"
            }, color = NavColors.Amber, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            OffRouteButton(1, if (choice.reorient) "Revenir à l'itinéraire prévu" else "Revenir à l'itinéraire", choice.back, NavColors.Electric, fasterIdx == 0) { onChoose(0) }
            OffRouteButton(2, if (choice.reorient) "Continuer dans ma direction" else "Nouvel itinéraire", choice.fresh, NavColors.Orange, fasterIdx == 1) { onChoose(1) }
            Text(if (choice.reorient) "Sans choix, je continue dans votre direction dans $left s." else "Sans choix, le plus rapide est pris dans $left s.",
                color = NavColors.TextDim, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun OffRouteButton(n: Int, title: String, r: fr.navgps.app.routing.Route, color: Color, faster: Boolean, onClick: () -> Unit) {
    val arrival = java.time.LocalTime.now().plusSeconds(r.durationMillis / 1000)
    Row(
        Modifier.fillMaxWidth().height(84.dp).clip(RoundedCornerShape(20.dp)).background(color.copy(alpha = 0.9f))
            .clickable(onClick = onClick).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(48.dp).clip(CircleShape).background(Color.White), contentAlignment = Alignment.Center) {
            Text("$n", color = color, fontWeight = FontWeight.Bold, fontSize = 28.sp)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${Format.durationShort(r.durationMillis)} · ${Format.distanceShort(r.distanceMeters)} · arrivée %02dh%02d".format(arrival.hour, arrival.minute) +
                if (faster) " · le plus rapide" else "",
                color = Color.White.copy(alpha = 0.92f), fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

package fr.navgps.app.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.ForkLeft
import androidx.compose.material.icons.filled.ForkRight
import androidx.compose.material.icons.filled.RoundaboutRight
import androidx.compose.material.icons.filled.Straight
import androidx.compose.material.icons.filled.TurnLeft
import androidx.compose.material.icons.filled.TurnRight
import androidx.compose.material.icons.filled.TurnSharpLeft
import androidx.compose.material.icons.filled.TurnSharpRight
import androidx.compose.material.icons.filled.TurnSlightLeft
import androidx.compose.material.icons.filled.TurnSlightRight
import androidx.compose.material.icons.filled.UTurnLeft
import androidx.compose.ui.graphics.vector.ImageVector
import fr.navgps.app.routing.ManeuverType

fun ManeuverType.icon(): ImageVector = when (this) {
    ManeuverType.DEPART, ManeuverType.CONTINUE -> Icons.Filled.Straight
    ManeuverType.SLIGHT_LEFT -> Icons.Filled.TurnSlightLeft
    ManeuverType.LEFT -> Icons.Filled.TurnLeft
    ManeuverType.SHARP_LEFT -> Icons.Filled.TurnSharpLeft
    ManeuverType.SLIGHT_RIGHT -> Icons.Filled.TurnSlightRight
    ManeuverType.RIGHT -> Icons.Filled.TurnRight
    ManeuverType.SHARP_RIGHT -> Icons.Filled.TurnSharpRight
    ManeuverType.KEEP_LEFT -> Icons.Filled.ForkLeft
    ManeuverType.KEEP_RIGHT -> Icons.Filled.ForkRight
    ManeuverType.EXIT_LEFT -> Icons.Filled.TurnSlightLeft
    ManeuverType.EXIT_RIGHT -> Icons.Filled.TurnSlightRight
    ManeuverType.UTURN -> Icons.Filled.UTurnLeft
    ManeuverType.ROUNDABOUT, ManeuverType.LEAVE_ROUNDABOUT -> Icons.Filled.RoundaboutRight
    ManeuverType.ARRIVE, ManeuverType.VIA -> Icons.Filled.Flag
}

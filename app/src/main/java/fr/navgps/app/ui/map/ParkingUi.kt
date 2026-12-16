package fr.navgps.app.ui.map

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.LocalParking
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.navgps.app.navigation.Format
import fr.navgps.app.routing.ParkingSpot
import fr.navgps.app.ui.theme.NavColors

/** « Où vous garer ? » : au départ, pour une destination en ville. */
@Composable
fun ParkingDialog(
    destination: String, options: List<ParkingSpot>, loading: Boolean,
    onChoose: (ParkingSpot) -> Unit, onKeep: () -> Unit, onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = NavColors.Navy,
        title = { Text("Où vous garer ?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Parkings les plus proches de $destination, avec le trajet à pied jusqu'à elle.",
                    color = NavColors.TextDim, style = MaterialTheme.typography.bodyMedium)
                if (loading) Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(22.dp), color = NavColors.Cyan, strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("Recherche des parkings…", color = NavColors.Text)
                }
                LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(options) { p -> ParkingRow(p, Modifier.clickable { onChoose(p) }) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onKeep) { Text("Garder ma destination") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } },
    )
}

/** Un parking : nom, adresse, marche jusqu'à la destination. [chosen] : celui où l'on va se garer. */
@Composable
fun ParkingRow(p: ParkingSpot, modifier: Modifier = Modifier, chosen: Boolean = false) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier.fillMaxWidth().clip(shape).background(NavColors.Glass)
            .border(if (chosen) 2.dp else 1.dp, if (chosen) NavColors.Cyan else NavColors.GlassBorder, shape).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.LocalParking, null, tint = Color.White,
            modifier = Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF1A73E8)).padding(4.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(p.name + if (chosen) " · choisi" else "", color = NavColors.Text, style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // Souterrain / à étages / en plein air / en bordure de rue, payant ou gratuit (si la carte le précise)
            Text(p.info.ifBlank { "Type et tarif non renseignés" }, color = if (p.info.isBlank()) NavColors.TextDim else NavColors.Amber,
                style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1)
            if (p.address.isNotBlank()) Text(p.address, color = NavColors.TextDim, style = MaterialTheme.typography.bodyMedium, maxLines = 2)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Filled.DirectionsWalk, null, tint = NavColors.Cyan, modifier = Modifier.size(18.dp))
                Text(" ${Format.distanceShort(p.walkMeters)} · ${Format.durationShort(p.walkMillis)} à pied",
                    color = NavColors.Cyan, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

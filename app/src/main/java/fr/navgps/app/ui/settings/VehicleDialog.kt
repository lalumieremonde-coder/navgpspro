package fr.navgps.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import fr.navgps.app.routing.Energy
import fr.navgps.app.routing.Vehicle
import fr.navgps.app.routing.VehicleCategory
import fr.navgps.app.ui.theme.NavColors
import java.util.Locale

/** Saisie de « Ma voiture » : modèle, année, énergie, catégorie, consommation officielle et prix manuel. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VehicleDialog(current: Vehicle?, onSave: (Vehicle?) -> Unit, onDismiss: () -> Unit) {
    val c = current ?: Vehicle()
    var brand by remember { mutableStateOf(c.brand) }
    var model by remember { mutableStateOf(c.model) }
    var year by remember { mutableStateOf(c.year?.toString() ?: "") }
    var energy by remember { mutableStateOf(c.energy) }
    var category by remember { mutableStateOf(c.category) }
    var official by remember { mutableStateOf(c.official?.let { fmt(it) } ?: "") }
    var price by remember { mutableStateOf(c.manualPrice?.let { "%.3f".format(Locale.FRANCE, it) } ?: "") }
    fun build() = Vehicle(brand.trim(), model.trim(), year.trim().toIntOrNull()?.takeIf { it in 1950..2100 }, energy, category,
        official.replace(',', '.').toDoubleOrNull()?.takeIf { it in 1.0..60.0 },
        price.replace(',', '.').toDoubleOrNull()?.takeIf { it in 0.05..5.0 })

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Ma voiture") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(brand, { brand = it }, label = { Text("Marque") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(model, { model = it }, label = { Text("Modèle") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                OutlinedTextField(year, { year = it.filter { ch -> ch.isDigit() }.take(4) }, label = { Text("Année") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                Text("Énergie", color = NavColors.TextDim, style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Energy.entries.forEach { e -> Chip(e.label, e == energy) { energy = e } }
                }
                Text("Catégorie", color = NavColors.TextDim, style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    VehicleCategory.entries.forEach { k -> Chip(k.label, k == category) { category = k } }
                }
                val est = build().copy(official = null).estimatedMixed()
                OutlinedTextField(official, { official = it }, singleLine = true,
                    label = { Text("Consommation mixte officielle (${energy.unit}/100 km)") },
                    placeholder = { Text("sinon estimée : ${fmt(est)}") },
                    supportingText = { Text("Sur la fiche technique ou le site de l'ADEME (Car Labelling). Laissez vide pour l'estimation.") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(price, { price = it }, singleLine = true,
                    label = { Text("Prix manuel (€/${energy.unit}), facultatif") },
                    supportingText = { Text(if (energy == Energy.ELECTRIC) "Prix du kWh (domicile ou borne)." else
                        "Utilisé seulement si les prix des stations ne sont pas disponibles (hors de France, sans réseau).") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton(onClick = { onSave(build()) }) { Text("Enregistrer", color = NavColors.Orange) } },
        dismissButton = {
            Row {
                if (current != null) TextButton(onClick = { onSave(null) }) { Text("Effacer", color = NavColors.Danger) }
                TextButton(onClick = onDismiss) { Text("Annuler", color = NavColors.TextDim) }
            }
        },
    )
}

private fun fmt(v: Double) = "%.1f".format(Locale.FRANCE, v)

@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(label, color = if (selected) NavColors.Text else NavColors.TextDim, style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.clip(RoundedCornerShape(12.dp))
            .background(if (selected) NavColors.Electric.copy(alpha = 0.25f) else NavColors.Surface)
            .border(1.dp, if (selected) NavColors.Cyan else NavColors.GlassBorder, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 6.dp))
}

package fr.navgps.app.ui.rides

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import fr.navgps.app.ride.BikeSetup
import fr.navgps.app.ride.RidingPosition
import fr.navgps.app.ride.TireType
import fr.navgps.app.ride.WheelSize
import fr.navgps.app.ui.theme.NavColors
import java.util.Locale

/**
 * Cycliste et vélo : poids, roues (diamètre, pneus, largeur, pression), position, transmission, assistance.
 * Ces réglages servent au calcul de la puissance et des calories des sorties.
 */
@Composable
fun BikeSetupEditor(s: BikeSetup, onChange: (BikeSetup) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KgField("Cycliste (kg)", s.riderKg, Modifier.weight(1f)) { onChange(s.copy(riderKg = it.coerceIn(20.0, 200.0))) }
            KgField("Vélo (kg)", s.bikeKg, Modifier.weight(1f)) { onChange(s.copy(bikeKg = it.coerceIn(3.0, 60.0))) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KgField("Bagages (kg)", s.luggageKg, Modifier.weight(1f)) { onChange(s.copy(luggageKg = it.coerceIn(0.0, 80.0))) }
            KgField("Les 2 roues (kg)", s.wheelsKg, Modifier.weight(1f)) { onChange(s.copy(wheelsKg = it.coerceIn(1.0, 10.0))) }
        }
        Head("Taille des roues")
        Choices(WheelSize.entries, s.wheel, { it.label }) { onChange(s.copy(wheel = it)) }
        Head("Pneus")
        Choices(TireType.entries, s.tire, { it.label }) { onChange(s.copy(tire = it)) }
        Text("Largeur des pneus : ${s.tireWidthMm} mm", style = MaterialTheme.typography.bodyMedium)
        Slider(value = s.tireWidthMm.toFloat(), onValueChange = { onChange(s.copy(tireWidthMm = Math.round(it))) },
            valueRange = 20f..65f, steps = 44, colors = sliderColors())
        val rec = s.recommendedBar()
        Text(if (s.pressureBar <= 0.0) "Pression : recommandée (≈ %.1f bar)".format(Locale.FRANCE, rec)
            else "Pression : %.1f bar".format(Locale.FRANCE, s.pressureBar), style = MaterialTheme.typography.bodyMedium)
        Slider(value = s.pressureBar.toFloat(), onValueChange = { v -> onChange(s.copy(pressureBar = if (v < 0.8f) 0.0 else Math.round(v * 10) / 10.0)) },
            valueRange = 0f..9f, colors = sliderColors())
        Head("Position sur le vélo")
        Choices(RidingPosition.entries, s.position, { it.label }) { onChange(s.copy(position = it)) }
        Text("Assistance électrique : " + if (s.assistPercent == 0) "aucune (vélo musculaire)" else "${s.assistPercent} % de l'effort",
            style = MaterialTheme.typography.bodyMedium)
        Slider(value = s.assistPercent.toFloat(), onValueChange = { onChange(s.copy(assistPercent = (Math.round(it / 10f) * 10))) },
            valueRange = 0f..80f, steps = 7, colors = sliderColors())
        Text("Rendement de la transmission : ${Math.round(s.drivetrain * 100)} %", style = MaterialTheme.typography.bodyMedium)
        Slider(value = s.drivetrain.toFloat(), onValueChange = { onChange(s.copy(drivetrain = Math.round(it * 100) / 100.0)) },
            valueRange = 0.90f..0.99f, steps = 8, colors = sliderColors())
        Text("Résistance au roulement calculée : Crr %.4f · traînée CdA %.2f m² · masse totale %.0f kg"
            .format(Locale.FRANCE, s.crr, s.position.cda, s.totalKg), color = NavColors.TextDim, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun sliderColors() = SliderDefaults.colors(thumbColor = NavColors.Success, activeTrackColor = NavColors.Success)

@Composable
private fun Head(t: String) = Text(t, style = MaterialTheme.typography.titleSmall, color = NavColors.Cyan, modifier = Modifier.padding(top = 4.dp))

@Composable
private fun <T> Choices(items: List<T>, selected: T, label: (T) -> String, onPick: (T) -> Unit) {
    Column {
        items.forEach { it ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onPick(it) }, verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = it == selected, onClick = { onPick(it) }, colors = RadioButtonDefaults.colors(selectedColor = NavColors.Success))
                Text(label(it), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun KgField(label: String, value: Double, modifier: Modifier, onValue: (Double) -> Unit) {
    var text by remember(value) { mutableStateOf(if (value % 1.0 == 0.0) value.toInt().toString() else "%.1f".format(Locale.FRANCE, value)) }
    OutlinedTextField(
        value = text,
        onValueChange = { t ->
            text = t.filter { it.isDigit() || it == ',' || it == '.' }.take(5)
            text.replace(',', '.').toDoubleOrNull()?.let(onValue)
        },
        label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier.width(140.dp),
    )
}

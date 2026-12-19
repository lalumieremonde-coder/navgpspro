package fr.navgps.app.ui.settings

import android.app.Activity
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import fr.navgps.app.ui.theme.NavColors
import fr.navgps.app.voice.AlertSounds

/** Une ligne « Zones de danger et radars : Carillon doux ›» ; un appui ouvre le choix du son. */
@Composable
fun SoundRow(label: String, value: String, onChange: (String) -> Unit) {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(NavColors.Surface.copy(alpha = 0.5f))
        .clickable { open = true }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, color = NavColors.Text, style = MaterialTheme.typography.bodyLarge)
            Text(AlertSounds.label(value, context), color = NavColors.Cyan, style = MaterialTheme.typography.bodyMedium)
        }
        IconButton(onClick = { preview(context, value) }) { Icon(Icons.AutoMirrored.Filled.VolumeUp, "Écouter", tint = NavColors.Sky) }
    }
    if (open) SoundPickerDialog(label, value, onPick = { onChange(it) }, onDismiss = { open = false })
}

private fun preview(context: android.content.Context, id: String) {
    Thread { AlertSounds.playBlocking(context.applicationContext, id) }.start()
}

@Composable
private fun SoundPickerDialog(title: String, current: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var sel by remember { mutableStateOf(current) }
    // Son du téléphone (sonneries, notifications, alarmes)
    val ringtone = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) {
            @Suppress("DEPRECATION")
            val uri = r.data?.getParcelableExtra<Uri>(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
            if (uri != null) { sel = "uri:$uri"; onPick(sel); preview(context, sel) }
        }
    }
    // Fichier audio personnel (gardé accessible après redémarrage)
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            sel = "uri:$uri"; onPick(sel); preview(context, sel)
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = NavColors.Night,
        title = { Text(title, color = NavColors.Text) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        ringtone.launch(Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
                            .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_NOTIFICATION or RingtoneManager.TYPE_ALARM)
                            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                            .putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, title))
                    }, modifier = Modifier.weight(1f)) { Text("Son du téléphone") }
                    OutlinedButton(onClick = { file.launch(arrayOf("audio/*")) }, modifier = Modifier.weight(1f)) { Text("Mon fichier") }
                }
                if (sel.startsWith("uri:")) Text("Choisi : ${AlertSounds.label(sel, context)}", color = NavColors.Cyan, style = MaterialTheme.typography.bodyMedium)
                LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    item {
                        Row(Modifier.fillMaxWidth().clickable { sel = "none"; onPick(sel) }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = sel == "none", onClick = { sel = "none"; onPick(sel) })
                            Text("Aucun son", color = NavColors.Text)
                        }
                    }
                    itemsIndexed(AlertSounds.sounds) { i, snd ->
                        val id = "tone:$i"
                        Row(Modifier.fillMaxWidth().clickable { sel = id; onPick(id); preview(context, id) }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = sel == id, onClick = { sel = id; onPick(id); preview(context, id) })
                            Text("${i + 1}. ${snd.name}", color = NavColors.Text, modifier = Modifier.weight(1f))
                            IconButton(onClick = { preview(context, id) }) { Icon(Icons.AutoMirrored.Filled.VolumeUp, "Écouter", tint = NavColors.Sky) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("OK") } },
    )
}

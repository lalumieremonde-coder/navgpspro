package fr.navgps.app.ui.map

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.navgps.app.data.Favorite
import fr.navgps.app.data.PlacesData
import fr.navgps.app.data.SavedPlace
import fr.navgps.app.ui.theme.NavColors

// ---------------- Enregistrer un favori ----------------

/**
 * Enregistrement d'une destination : nom, catégorie (existante ou nouvelle),
 * destination seule ou trajet complet (départ + destination + mode).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SaveFavoriteDialog(
    placeName: String,
    originName: String?,
    categories: List<String>,
    defaultFullTrip: Boolean,
    onSave: (label: String, category: String, fullTrip: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var label by remember { mutableStateOf(placeName) }
    var category by remember { mutableStateOf(categories.firstOrNull() ?: "Favoris") }
    var newCat by remember { mutableStateOf("") }
    var adding by remember { mutableStateOf(categories.isEmpty()) }
    var fullTrip by remember { mutableStateOf(defaultFullTrip) }
    val chosen = if (adding) newCat.trim() else category
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = NavColors.Navy,
        title = { Text("Enregistrer") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(value = label, onValueChange = { label = it }, singleLine = true,
                    label = { Text("Nom") }, modifier = Modifier.fillMaxWidth())
                Text("Catégorie", color = NavColors.TextDim, style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    categories.forEach { c -> Chip(c, selected = !adding && c == category) { category = c; adding = false } }
                    Chip("+ Nouvelle", selected = adding, icon = Icons.Filled.Add) { adding = true }
                }
                if (adding) OutlinedTextField(value = newCat, onValueChange = { newCat = it }, singleLine = true,
                    label = { Text("Nom de la nouvelle catégorie") }, modifier = Modifier.fillMaxWidth())
                Text("Mémoriser", color = NavColors.TextDim, style = MaterialTheme.typography.labelLarge)
                Choice("La destination seule", !fullTrip) { fullTrip = false }
                Choice("Le trajet complet : départ (${originName ?: "ma position"}), destination et mode", fullTrip) { fullTrip = true }
            }
        },
        confirmButton = {
            TextButton(enabled = chosen.isNotBlank(), onClick = { onSave(label.trim().ifBlank { placeName }, chosen, fullTrip) }) {
                Text("Enregistrer", color = NavColors.Cyan)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler", color = NavColors.TextDim) } },
    )
}

@Composable
private fun Chip(text: String, selected: Boolean, icon: ImageVector? = null, onClick: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(if (selected) NavColors.Electric.copy(alpha = 0.3f) else NavColors.Surface)
            .border(1.dp, if (selected) NavColors.Cyan else NavColors.GlassBorder, RoundedCornerShape(50))
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon?.let { Icon(it, null, tint = NavColors.Cyan, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)) }
        Text(text, color = NavColors.Text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun Choice(text: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = onClick, colors = RadioButtonDefaults.colors(selectedColor = NavColors.Cyan))
        Text(text, color = NavColors.Text, style = MaterialTheme.typography.bodyMedium)
    }
}

// ---------------- Récents et favoris dans la recherche ----------------

/** Ligne « récent » (horloge) : utilisée vide (historique) et pendant la saisie (correspondances). */
fun LazyListScope.historyItems(items: List<SavedPlace>, onPick: (SavedPlace) -> Unit, onRemove: (SavedPlace) -> Unit) {
    items(items, key = { "h|${it.name}|${it.lat}|${it.lon}" }) { h ->
        SimpleRow(Icons.Filled.History, NavColors.TextDim, h.name, h.detail, onClick = { onPick(h) }) {
            IconButton(onClick = { onRemove(h) }) { Icon(Icons.Filled.Close, "Retirer de l'historique", tint = NavColors.TextDim) }
        }
    }
}

fun LazyListScope.favoriteItems(
    data: PlacesData, category: String?, onCategory: (String?) -> Unit,
    onPick: (Favorite) -> Unit, onManage: () -> Unit,
) {
    if (data.favorites.isEmpty() && data.history.isEmpty()) return
    item(key = "fav-head") {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
            Icon(Icons.Filled.Star, null, tint = NavColors.Amber, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Mes lieux", color = NavColors.Text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = onManage) {
                Icon(Icons.Filled.Tune, null, tint = NavColors.Cyan, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Gérer", color = NavColors.Cyan)
            }
        }
    }
    if (data.favorites.isEmpty()) {
        item(key = "fav-empty") {
            Text("Touchez l'étoile sur la fiche d'un lieu ou d'un itinéraire pour l'enregistrer ici.",
                color = NavColors.TextDim, style = MaterialTheme.typography.bodyMedium)
        }
        return
    }
    val used = data.categories.filter { c -> data.favorites.any { it.category == c } }
    item(key = "fav-cats") {
        androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Chip("Tous", selected = category == null) { onCategory(null) } }
            items(used) { c -> Chip(c, selected = c == category) { onCategory(c) } }
        }
    }
    val list = data.favorites.filter { category == null || it.category == category }
    items(list, key = { "f|${it.id}" }) { f -> FavoriteRow(f, onClick = { onPick(f) }) }
    item(key = "hist-head") {
        if (data.history.isNotEmpty()) Text("Récents", color = NavColors.Text, style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(top = 10.dp))
    }
}

@Composable
private fun FavoriteRow(f: Favorite, onClick: () -> Unit, trailing: @Composable () -> Unit = {}) {
    val sub = if (f.fullTrip) "Trajet : ${f.origin?.name ?: "ma position"} → ${f.place.name}" +
        (f.travelMode?.let { " · ${it.label.lowercase()}" } ?: "")
    else listOf(f.category, f.place.detail).filter { it.isNotBlank() }.joinToString(" · ")
    SimpleRow(if (f.fullTrip) Icons.Filled.Route else Icons.Filled.Star, if (f.fullTrip) NavColors.Cyan else NavColors.Amber,
        f.title, sub, onClick = onClick, trailing = trailing)
}

@Composable
private fun SimpleRow(
    icon: ImageVector, tint: Color, title: String, sub: String, onClick: () -> Unit,
    trailing: @Composable () -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(NavColors.Surface.copy(alpha = 0.7f))
            .clickable(onClick = onClick).padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(38.dp).clip(CircleShape).background(tint.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = tint)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.bodyMedium, color = NavColors.TextDim,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing()
    }
}

// ---------------- Gestion des catégories et favoris ----------------

/** Actions de gestion, regroupées pour alléger les signatures. */
class PlacesActions(
    val addCategory: (String) -> Unit,
    val renameCategory: (String, String) -> Unit,
    val deleteCategory: (String, Boolean) -> Unit,
    val moveCategory: (String, Int) -> Unit,
    val renameFavorite: (Favorite, String) -> Unit,
    val moveFavorite: (Favorite, String) -> Unit,
    val removeFavorite: (Favorite) -> Unit,
    val clearHistory: () -> Unit,
)

@Composable
fun ManagePlacesDialog(data: PlacesData, actions: PlacesActions, onDismiss: () -> Unit) {
    var renameCat by remember { mutableStateOf<String?>(null) }
    var deleteCat by remember { mutableStateOf<String?>(null) }
    var renameFav by remember { mutableStateOf<Favorite?>(null) }
    var addingCat by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = NavColors.Navy,
        title = { Text("Mes lieux") },
        text = {
            LazyColumn(Modifier.heightIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                data.categories.forEachIndexed { i, c ->
                    item(key = "c|$c") {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = if (i == 0) 0.dp else 10.dp)) {
                            Text(c, color = NavColors.Cyan, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f),
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            SmallIcon(Icons.Filled.ArrowUpward, "Monter", enabled = i > 0) { actions.moveCategory(c, -1) }
                            SmallIcon(Icons.Filled.ArrowDownward, "Descendre", enabled = i < data.categories.size - 1) { actions.moveCategory(c, 1) }
                            SmallIcon(Icons.Filled.Edit, "Renommer") { renameCat = c }
                            SmallIcon(Icons.Filled.Delete, "Supprimer", tint = NavColors.Danger) { deleteCat = c }
                        }
                    }
                    val favs = data.favorites.filter { it.category == c }
                    if (favs.isEmpty()) item(key = "c-empty|$c") {
                        Text("Aucun lieu", color = NavColors.TextDim, style = MaterialTheme.typography.bodyMedium)
                    }
                    items(favs, key = { "m|${it.id}" }) { f ->
                        var menu by remember { mutableStateOf(false) }
                        FavoriteRow(f, onClick = { menu = true }) {
                            Box {
                                SmallIcon(Icons.Filled.Edit, "Modifier") { menu = true }
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                    DropdownMenuItem(text = { Text("Renommer") }, onClick = { menu = false; renameFav = f })
                                    data.categories.filter { it != f.category }.forEach { other ->
                                        DropdownMenuItem(text = { Text("Déplacer vers « $other »") }, onClick = { menu = false; actions.moveFavorite(f, other) })
                                    }
                                    DropdownMenuItem(text = { Text("Supprimer", color = NavColors.Danger) }, onClick = { menu = false; actions.removeFavorite(f) })
                                }
                            }
                        }
                    }
                }
                item(key = "add-cat") {
                    TextButton(onClick = { addingCat = true }) {
                        Icon(Icons.Filled.Add, null, tint = NavColors.Cyan); Spacer(Modifier.width(6.dp))
                        Text("Nouvelle catégorie", color = NavColors.Cyan)
                    }
                }
                item(key = "clear-h") {
                    TextButton(onClick = { confirmClear = true }, enabled = data.history.isNotEmpty()) {
                        Icon(Icons.Filled.History, null, tint = NavColors.TextDim); Spacer(Modifier.width(6.dp))
                        Text("Effacer l'historique des recherches (${data.history.size})", color = NavColors.TextDim)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fermer", color = NavColors.Cyan) } },
    )

    renameCat?.let { c -> TextPrompt("Renommer la catégorie", c, onOk = { actions.renameCategory(c, it); renameCat = null }) { renameCat = null } }
    if (addingCat) TextPrompt("Nouvelle catégorie", "", onOk = { actions.addCategory(it); addingCat = false }) { addingCat = false }
    renameFav?.let { f -> TextPrompt("Renommer", f.title, onOk = { actions.renameFavorite(f, it); renameFav = null }) { renameFav = null } }
    deleteCat?.let { c ->
        val n = data.favorites.count { it.category == c }
        val target = data.categories.firstOrNull { it != c }
        AlertDialog(
            onDismissRequest = { deleteCat = null }, containerColor = NavColors.Navy,
            title = { Text("Supprimer « $c » ?") },
            text = { Text(if (n == 0) "Cette catégorie est vide." else "Elle contient $n lieu(x).", color = NavColors.Text) },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End) {
                    if (n > 0 && target != null) TextButton(onClick = { actions.deleteCategory(c, false); deleteCat = null }) {
                        Text("Supprimer et déplacer les lieux vers « $target »", color = NavColors.Cyan)
                    }
                    TextButton(onClick = { actions.deleteCategory(c, true); deleteCat = null }) {
                        Text(if (n > 0) "Supprimer avec ses lieux" else "Supprimer", color = NavColors.Danger)
                    }
                }
            },
            dismissButton = { TextButton(onClick = { deleteCat = null }) { Text("Annuler", color = NavColors.TextDim) } },
        )
    }
    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false }, containerColor = NavColors.Navy,
        title = { Text("Effacer l'historique ?") },
        text = { Text("Les favoris sont conservés.", color = NavColors.Text) },
        confirmButton = { TextButton(onClick = { actions.clearHistory(); confirmClear = false }) { Text("Effacer", color = NavColors.Danger) } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Annuler", color = NavColors.TextDim) } },
    )
}

@Composable
private fun SmallIcon(icon: ImageVector, label: String, enabled: Boolean = true, tint: Color = NavColors.TextDim, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(38.dp)) {
        Icon(icon, label, tint = if (enabled) tint else tint.copy(alpha = 0.3f), modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun TextPrompt(title: String, initial: String, onOk: (String) -> Unit, onDismiss: () -> Unit) {
    var v by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = NavColors.Navy,
        title = { Text(title) },
        text = { OutlinedTextField(value = v, onValueChange = { v = it }, singleLine = true, modifier = Modifier.fillMaxWidth()) },
        confirmButton = { TextButton(enabled = v.isNotBlank(), onClick = { onOk(v.trim()) }) { Text("OK", color = NavColors.Cyan) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler", color = NavColors.TextDim) } },
    )
}

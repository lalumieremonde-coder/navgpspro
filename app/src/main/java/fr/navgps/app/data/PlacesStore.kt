package fr.navgps.app.data

import android.content.Context
import fr.navgps.app.core.LatLon
import fr.navgps.app.routing.TravelMode
import fr.navgps.app.search.Place
import fr.navgps.app.search.PlaceKind
import fr.navgps.app.search.PoiCategory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/** Lieu enregistré (forme sérialisable de [Place]). */
@Serializable
data class SavedPlace(
    val name: String,
    val detail: String = "",
    val kind: String = "POI",
    val category: String? = null,
    val lat: Double,
    val lon: Double,
) {
    fun toPlace(from: LatLon? = null) = Place(
        name, detail, runCatching { PlaceKind.valueOf(kind) }.getOrDefault(PlaceKind.POI),
        category?.let { PoiCategory.of(it) }, LatLon(lat, lon),
        from?.let { fr.navgps.app.core.Geo.distance(it, LatLon(lat, lon)) },
    )

    fun samePlace(o: SavedPlace) = name == o.name && fr.navgps.app.core.Geo.distance(LatLon(lat, lon), LatLon(o.lat, o.lon)) < 30

    companion object {
        fun of(p: Place) = SavedPlace(p.name, p.detail, p.kind.name, p.category?.code, p.location.lat, p.location.lon)
    }
}

/**
 * Favori : soit une destination seule, soit un trajet complet
 * (départ + destination + mode ; départ absent = « ma position »).
 */
@Serializable
data class Favorite(
    val id: String = UUID.randomUUID().toString(),
    val category: String,
    val place: SavedPlace,
    val fullTrip: Boolean = false,
    val origin: SavedPlace? = null,
    val mode: String? = null,
    val label: String = "",
    val savedAt: Long = System.currentTimeMillis(),
    /** Étapes du trajet complet (dans l'ordre). */
    val stops: List<SavedPlace> = emptyList(),
    /** Arrêts prévus (station, borne, aire) : durée et but. */
    val stopExtras: List<SavedStopExtra> = emptyList(),
) {
    val title get() = label.ifBlank { place.name }
    val travelMode get() = mode?.let { runCatching { TravelMode.valueOf(it) }.getOrNull() }
}

/** Durée et but d'un arrêt enregistré avec un trajet favori. */
@Serializable
data class SavedStopExtra(val lat: Double, val lon: Double, val pauseMinutes: Int, val purpose: String = "", val place: String = "")

@Serializable
data class PlacesData(
    val history: List<SavedPlace> = emptyList(),
    val categories: List<String> = listOf("Favoris", "Travail", "Loisirs"),
    val favorites: List<Favorite> = emptyList(),
)

/** Historique des destinations et favoris classés par catégories (fichier JSON local). */
class PlacesStore(context: Context) {
    private val file = File(context.filesDir, "places.json")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val _data = MutableStateFlow(load())
    val data: StateFlow<PlacesData> = _data.asStateFlow()

    private fun load(): PlacesData = runCatching {
        if (file.exists()) json.decodeFromString(PlacesData.serializer(), file.readText()) else PlacesData()
    }.getOrDefault(PlacesData())

    @Synchronized
    private fun edit(f: (PlacesData) -> PlacesData) {
        val next = f(_data.value)
        _data.value = next
        runCatching {
            val tmp = File(file.path + ".tmp")
            tmp.writeText(json.encodeToString(PlacesData.serializer(), next))
            tmp.renameTo(file)
        }
    }

    // --- Historique ---
    fun addHistory(p: Place) = edit { d ->
        val s = SavedPlace.of(p)
        d.copy(history = (listOf(s) + d.history.filterNot { it.samePlace(s) }).take(MAX_HISTORY))
    }
    fun removeHistory(s: SavedPlace) = edit { d -> d.copy(history = d.history.filterNot { it.samePlace(s) }) }
    fun clearHistory() = edit { it.copy(history = emptyList()) }

    /** Lieux importés ajoutés à la fin de l'historique (sans doublons). Renvoie le nombre ajouté. */
    fun importHistory(list: List<SavedPlace>): Int {
        val before = _data.value.history.size
        edit { d ->
            val cur = d.history.toMutableList()
            for (p in list) if (cur.none { it.samePlace(p) }) cur += p
            d.copy(history = cur.take(MAX_HISTORY))
        }
        return (_data.value.history.size - before).coerceAtLeast(0)
    }

    /** Historique filtré par la saisie (tous les mots doivent apparaître, sans accents). */
    fun matchHistory(query: String, limit: Int = 4): List<SavedPlace> {
        val words = norm(query).split(' ').filter { it.isNotBlank() }
        if (words.isEmpty()) return _data.value.history.take(8)
        return _data.value.history.filter { h -> val t = norm(h.name + " " + h.detail); words.all { t.contains(it) } }.take(limit)
    }

    // --- Catégories ---
    fun addCategory(name: String) = edit { d ->
        val n = name.trim()
        if (n.isBlank() || d.categories.any { it.equals(n, true) }) d else d.copy(categories = d.categories + n)
    }
    fun renameCategory(old: String, new: String) = edit { d ->
        val n = new.trim()
        if (n.isBlank() || d.categories.any { it.equals(n, true) && it != old }) d
        else d.copy(categories = d.categories.map { if (it == old) n else it },
            favorites = d.favorites.map { if (it.category == old) it.copy(category = n) else it })
    }
    /** Supprime la catégorie ; ses favoris vont dans la première catégorie restante (ou sont supprimés). */
    fun deleteCategory(name: String, deleteFavorites: Boolean) = edit { d ->
        val rest = d.categories.filter { it != name }
        val target = rest.firstOrNull()
        d.copy(categories = rest, favorites = d.favorites.mapNotNull {
            when {
                it.category != name -> it
                deleteFavorites || target == null -> null
                else -> it.copy(category = target)
            }
        })
    }
    fun moveCategory(name: String, delta: Int) = edit { d ->
        val i = d.categories.indexOf(name); val j = i + delta
        if (i < 0 || j !in d.categories.indices) d
        else d.copy(categories = d.categories.toMutableList().apply { add(j, removeAt(i)) })
    }

    // --- Favoris ---
    fun addFavorite(f: Favorite) = edit { d ->
        val cats = if (f.category in d.categories) d.categories else d.categories + f.category
        d.copy(categories = cats, favorites = d.favorites + f)
    }
    fun updateFavorite(f: Favorite) = edit { d -> d.copy(favorites = d.favorites.map { if (it.id == f.id) f else it }) }
    fun removeFavorite(id: String) {
        edit { d -> d.copy(favorites = d.favorites.filterNot { it.id == id }) }
        TripCache.delete(dir, id)
    }

    private val dir = context.filesDir
    fun isFavorite(p: Place): Boolean { val s = SavedPlace.of(p); return _data.value.favorites.any { it.place.samePlace(s) } }

    companion object {
        const val MAX_HISTORY = 30
        fun norm(s: String): String = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "").replace(Regex("[^a-z0-9]+"), " ").trim()
    }
}

package fr.navgps.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Un trajet guidé (réel, pas une simulation) : date et heures, départ et destination, distance et durées. */
@Serializable
data class TripRecord(
    val startedAt: Long,
    val endedAt: Long,
    val from: String,
    val to: String,
    val distanceMeters: Double,
    val durationMs: Long,
    val movingMs: Long,
    val maxKmh: Int,
    val mode: String,
    val arrived: Boolean,
    val toLat: Double? = null,
    val toLon: Double? = null,
) {
    val avgKmh: Double get() = if (durationMs > 0) distanceMeters / (durationMs / 1000.0) * 3.6 else 0.0
}

/** Journal des trajets (fichier JSON local), avec export et import CSV / Excel. */
class TripLog(context: Context) {
    private val file = File(context.filesDir, "journal-trajets.json")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val _trips = MutableStateFlow(load())
    val trips: StateFlow<List<TripRecord>> = _trips.asStateFlow()

    private fun load(): List<TripRecord> = runCatching {
        json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(TripRecord.serializer()), file.readText())
    }.getOrDefault(emptyList())

    @Synchronized
    private fun save(list: List<TripRecord>) {
        val sorted = list.sortedByDescending { it.startedAt }
        _trips.value = sorted
        runCatching {
            val tmp = File(file.path + ".tmp")
            tmp.writeText(json.encodeToString(kotlinx.serialization.builtins.ListSerializer(TripRecord.serializer()), sorted))
            tmp.renameTo(file)
        }
    }

    /** Ajoute un trajet (remplace celui de même heure de départ, ex. trajet repris d'un tracé interrompu). */
    fun add(t: TripRecord) = save(_trips.value.filterNot { it.startedAt == t.startedAt } + t)
    fun remove(t: TripRecord) = save(_trips.value.filterNot { it.startedAt == t.startedAt })
    fun clear() = save(emptyList())

    /** Ajoute les trajets importés (ceux déjà présents, même heure de départ, ne sont pas doublés). Renvoie le nombre ajouté. */
    fun merge(list: List<TripRecord>): Int {
        val have = _trips.value.map { it.startedAt / 60_000 }.toSet()
        val add = list.filter { it.startedAt / 60_000 !in have }.distinctBy { it.startedAt / 60_000 }
        if (add.isNotEmpty()) save(_trips.value + add)
        return add.size
    }

    companion object {
        private val DAY = SimpleDateFormat("dd/MM/yyyy", Locale.FRANCE)
        private val HOUR = SimpleDateFormat("HH:mm", Locale.FRANCE)
        private val ISO = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.ROOT)

        val TRIP_HEADER = listOf("Date", "Heure de départ", "Heure d'arrivée", "Départ", "Destination", "Distance (km)",
            "Durée (min)", "Durée en mouvement (min)", "Vitesse moyenne (km/h)", "Vitesse max (km/h)", "Mode", "Arrivé",
            "Début (ISO)", "Fin (ISO)", "Latitude destination", "Longitude destination")
        val HISTORY_HEADER = listOf("Nom", "Détail", "Type", "Catégorie", "Latitude", "Longitude")

        private fun r1(v: Double) = Math.round(v * 10) / 10.0
        private fun modeLabel(m: String) = when (m) { "CAR" -> "Voiture"; "BIKE" -> "Vélo"; "FOOT" -> "À pied"; else -> m }
        private fun modeCode(s: String) = when (s.trim().lowercase()) { "voiture", "car" -> "CAR"; "vélo", "velo", "bike" -> "BIKE"; "à pied", "a pied", "foot" -> "FOOT"; else -> "CAR" }

        fun tripsTable(list: List<TripRecord>) = Table("Trajets", TRIP_HEADER, list.map { t ->
            synchronized(DAY) {
                listOf(DAY.format(Date(t.startedAt)), HOUR.format(Date(t.startedAt)), HOUR.format(Date(t.endedAt)), t.from, t.to,
                    r1(t.distanceMeters / 1000), r1(t.durationMs / 60_000.0), r1(t.movingMs / 60_000.0), r1(t.avgKmh), t.maxKmh,
                    modeLabel(t.mode), if (t.arrived) "oui" else "non", ISO.format(Date(t.startedAt)), ISO.format(Date(t.endedAt)),
                    t.toLat, t.toLon)
            }
        })

        fun historyTable(list: List<SavedPlace>) = Table("Historique", HISTORY_HEADER, list.map { p ->
            listOf(p.name, p.detail, p.kind, p.category, p.lat, p.lon)
        })

        private fun num(s: String?): Double? = s?.trim()?.replace(" ", "")?.replace('\u00A0', ' ')?.replace(" ", "")?.replace(',', '.')?.toDoubleOrNull()

        /** Trajets d'un tableau importé (colonnes reconnues par leur nom ; dates ISO si présentes, sinon date + heures). */
        fun tripsFrom(t: Table): List<TripRecord> {
            fun col(name: String) = t.header.indexOfFirst { it.trim().equals(name, ignoreCase = true) }
            val cDate = col("Date"); val cH0 = col("Heure de départ"); val cH1 = col("Heure d'arrivée")
            val cFrom = col("Départ"); val cTo = col("Destination"); val cKm = col("Distance (km)")
            val cDur = col("Durée (min)"); val cMov = col("Durée en mouvement (min)"); val cMax = col("Vitesse max (km/h)")
            val cMode = col("Mode"); val cArr = col("Arrivé"); val cIso0 = col("Début (ISO)"); val cIso1 = col("Fin (ISO)")
            val cLat = col("Latitude destination"); val cLon = col("Longitude destination")
            if (cKm < 0 || (cIso0 < 0 && cDate < 0)) return emptyList()
            val dayHour = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.FRANCE)
            return t.rows.mapNotNull { r ->
                fun at(i: Int) = r.getOrNull(i)?.toString()?.trim().orEmpty().takeIf { i >= 0 }
                runCatching {
                    val dur = ((num(at(cDur)) ?: 0.0) * 60_000).toLong()
                    val start = at(cIso0)?.takeIf { it.isNotEmpty() }?.let { synchronized(ISO) { ISO.parse(it)!!.time } }
                        ?: synchronized(dayHour) { dayHour.parse("${at(cDate)} ${at(cH0)?.ifEmpty { "00:00" } ?: "00:00"}")!!.time }
                    val end = at(cIso1)?.takeIf { it.isNotEmpty() }?.let { synchronized(ISO) { ISO.parse(it)!!.time } } ?: (start + dur)
                    TripRecord(start, end, at(cFrom).orEmpty(), at(cTo).orEmpty(), (num(at(cKm)) ?: 0.0) * 1000,
                        if (dur > 0) dur else end - start, ((num(at(cMov)) ?: 0.0) * 60_000).toLong(), num(at(cMax))?.toInt() ?: 0,
                        modeCode(at(cMode).orEmpty()), at(cArr)?.lowercase()?.startsWith("o") != false, num(at(cLat)), num(at(cLon)))
                }.getOrNull()
            }
        }

        fun historyFrom(t: Table): List<SavedPlace> {
            fun col(name: String) = t.header.indexOfFirst { it.trim().equals(name, ignoreCase = true) }
            val cN = col("Nom"); val cD = col("Détail"); val cK = col("Type"); val cC = col("Catégorie"); val cLa = col("Latitude"); val cLo = col("Longitude")
            if (cN < 0 || cLa < 0 || cLo < 0) return emptyList()
            return t.rows.mapNotNull { r0 ->
                val r = r0.map { it?.toString() }
                val la = num(r.getOrNull(cLa)) ?: return@mapNotNull null
                val lo = num(r.getOrNull(cLo)) ?: return@mapNotNull null
                val name = r.getOrNull(cN)?.trim().orEmpty().ifEmpty { return@mapNotNull null }
                SavedPlace(name, r.getOrNull(cD)?.trim().orEmpty(), r.getOrNull(cK)?.trim()?.ifEmpty { null } ?: "POI",
                    r.getOrNull(cC)?.trim()?.ifEmpty { null }, la, lo)
            }
        }
    }
}

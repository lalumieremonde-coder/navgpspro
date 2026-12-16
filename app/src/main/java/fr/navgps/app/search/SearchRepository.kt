package fr.navgps.app.search

import android.database.sqlite.SQLiteDatabase
import android.os.CancellationSignal
import fr.navgps.app.core.Geo
import fr.navgps.app.core.LatLon
import java.io.File
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.cos

enum class PlaceKind(val label: String, val priority: Int) {
    CITY("Ville", 0), ADDRESS("Adresse", 2), STREET("Rue", 1), POI("Lieu", 3);

    companion object {
        fun of(code: String) = when (code) {
            "city" -> CITY; "street" -> STREET; "address" -> ADDRESS; else -> POI
        }
    }
}

/** Catégories de points d'intérêt (codes produits par tools/build_search_index.py). */
enum class PoiCategory(val code: String, val label: String) {
    RESTAURANT("restaurant", "Restaurants"),
    CAFE("cafe", "Cafés & bars"),
    MUSEUM("museum", "Musées"),
    MONUMENT("monument", "Sites & monuments"),
    FUEL("fuel", "Stations-service"),
    CHARGING("charging", "Bornes de recharge"),
    PARKING("parking", "Parkings"),
    HOTEL("hotel", "Hôtels"),
    SHOP("shop", "Commerces"),
    HEALTH("health", "Santé"),
    PARK("park", "Parcs & nature"),
    TRANSPORT("transport", "Gares & transports"),
    PUBLIC("public", "Mairies & services publics"),
    EDUCATION("education", "Écoles & universités"),
    BUSINESS("business", "Entreprises & artisans"),
    CULTURE("culture", "Spectacles & loisirs"),
    SPORT("sport", "Sport"),
    OTHER("other", "Autres");

    companion object {
        fun of(code: String?) = entries.firstOrNull { it.code == code } ?: OTHER
    }
}

/** Recherche détaillée (champs séparés), transmise dans la même chaîne que la recherche simple. */
data class AddressQuery(val street: String, val city: String, val country: String) {
    fun encode(): String = SEP + listOf(street, city, country).joinToString(SEP.toString()) { it.replace(SEP, ' ') }
    val isBlank: Boolean get() = street.isBlank() && city.isBlank()

    companion object {
        const val SEP = '\u001F'
        fun decode(s: String): AddressQuery? {
            if (!s.startsWith(SEP)) return null
            val p = s.substring(1).split(SEP)
            return AddressQuery(p.getOrElse(0) { "" }, p.getOrElse(1) { "" }, p.getOrElse(2) { "" })
        }
        /** Vrai si la saisie (simple ou détaillée) est vide. */
        fun isBlankQuery(s: String): Boolean = decode(s)?.isBlank ?: s.isBlank()
    }
}

data class Place(
    val name: String,
    val detail: String,
    val kind: PlaceKind,
    val category: PoiCategory?,
    val location: LatLon,
    val distanceMeters: Double? = null,
    /** Trouvé par la recherche en ligne (source affichée : « OpenStreetMap », « Base Adresse Nationale »). */
    val onlineSource: String? = null,
)

/**
 * Recherche d'adresses et de lieux hors ligne : une base SQLite (FTS4) par région.
 * Schéma (cf. tools/build_search_index.py) :
 *   places(id INTEGER PRIMARY KEY, name, detail, kind, category, lat, lon)
 *   places_fts USING fts4(search, tokenize=simple)  -- docid = places.id, texte normalisé
 */
class SearchRepository {
    private val dbs = ConcurrentHashMap<String, SQLiteDatabase>()
    /** Un seul fil, basse priorité : prépare les listes de localités carte après carte. */
    private val warmer = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "villes").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
    }

    fun open(regionId: String, file: File) {
        if (dbs.containsKey(regionId) || !file.exists()) return
        runCatching {
            val db = SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
            dbs[regionId] = db
            // Liste des localités préparée tout de suite, en arrière-plan : la première recherche n'attend pas
            warmer.execute { runCatching { if (dbs[regionId] === db) citiesOf(regionId, db) } }
        }
    }

    fun close(regionId: String) {
        cityCache.remove(regionId)
        dbs.remove(regionId)?.close()
    }

    fun closeAll() {
        cityCache.clear()
        dbs.values.forEach { it.close() }
        dbs.clear()
    }

    fun search(query: String, near: LatLon?, limit: Int = 30, signal: CancellationSignal? = null): List<Place> {
        AddressQuery.decode(query)?.let { return searchStructured(it, near, limit, signal) }
        val tokens = normalize(query).split(' ').filter { it.isNotBlank() }
        if (tokens.isEmpty()) return emptyList()
        // Recherche par préfixe sur chaque mot : « 12 rue vic hug » trouve « 12 Rue Victor Hugo »
        val match = tokens.joinToString(" ") { "${it.replace("\"", "")}*" }
        val out = ArrayList<Place>()
        for ((id, db) in dbs) {
            // Les villes d'abord (liste en mémoire) : sinon « Reims » serait noyé sous les « rue de Reims » de toute la région
            out += citySearch(id, db, tokens, near, 50)
            if (signal?.isCanceled == true) return emptyList()
            out += query(db, match, near, "", 400, signal)
        }
        val qNorm = normalize(query)
        return rank(out, qNorm, near).take(limit)
    }

    /** Recherche détaillée : rue (et numéro), ville, pays dans des champs séparés. */
    fun searchStructured(q: AddressQuery, near: LatLon?, limit: Int = 30, signal: CancellationSignal? = null): List<Place> {
        val street = normalize(q.street); val city = normalize(q.city)
        if (street.isEmpty() && city.isEmpty()) return emptyList()
        val targets = dbs.filterKeys { id -> q.country.isBlank() || normalize(countryOf(id)).startsWith(normalize(q.country)) ||
            normalize(q.country).startsWith(normalize(countryOf(id))) }.values
        val out = ArrayList<Place>()
        val cityMatch = city.split(' ').filter { it.isNotEmpty() }.joinToString(" ") { "$it*" }
        for ((id, db) in dbs.filterValues { it in targets }) {
            if (street.isEmpty()) {
                out += citySearch(id, db, city.split(' ').filter { it.isNotEmpty() }, near, 200)
            } else {
                val m = (street.split(' ') + city.split(' ')).filter { it.isNotEmpty() }.joinToString(" ") { "$it*" }
                if (signal?.isCanceled == true) return emptyList()
                out += query(db, m, near, "AND p.kind != 'city'", 600, signal).filter { p ->
                    // La ville doit être celle de l'adresse (pas une rue qui porte son nom)
                    city.isEmpty() || cityMatches(normalize(p.detail), city)
                }
            }
        }
        return if (street.isEmpty()) rank(out, city, near).take(limit) else rank(out, street, near).take(limit)
    }

    private fun cityMatches(detail: String, city: String): Boolean {
        val words = detail.split(' ')
        val c = city.split(' ').filter { it.isNotEmpty() }
        // tous les mots de la ville saisie, dans l'ordre, au début de mots du détail (« 51100 Reims »)
        return c.all { w -> words.any { it.startsWith(w) } }
    }

    private fun query(db: SQLiteDatabase, match: String, near: LatLon?, extra: String, limit: Int, signal: CancellationSignal?): List<Place> = runCatching {
        val out = ArrayList<Place>()
        db.rawQuery(
            """SELECT p.name, p.detail, p.kind, p.category, p.lat, p.lon
               FROM places_fts f CROSS JOIN places p ON p.id = f.docid
               WHERE places_fts MATCH ? $extra LIMIT $limit""",
            arrayOf(match),
            signal, // saisie modifiée : la requête en cours est abandonnée au lieu de bloquer la base
        ).use { c ->
            while (c.moveToNext()) out += row(c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getDouble(4), c.getDouble(5), near)
        }
        out
    }.getOrDefault(emptyList())

    private fun rank(list: List<Place>, qNorm: String, near: LatLon?): List<Place> = list
        .distinctBy { "${it.name}|${it.detail}" }
        .sortedWith(
            compareBy<Place>(
                // nom identique à la saisie, puis nom qui commence par la saisie
                { val n = normalize(it.name); if (n == qNorm) 0 else if (n.startsWith(qNorm)) 1 else 2 },
                { it.kind.priority },
                // ville avant village, avant hameau ou quartier
                { if (it.kind == PlaceKind.CITY) (if (it.detail.contains("Ville")) 0 else if (it.detail.contains("Village")) 1 else 2) else 0 },
                { it.distanceMeters ?: Double.MAX_VALUE },
                { it.name.length },
            )
        )

    private class CityRec(val name: String, val lat: Double, val lon: Double, val rank: Int, val detail: String = "") {
        /** Nom normalisé (« saint affrique »), pour la recherche par début de mot ; calculé à la première recherche. */
        val norm: String by lazy(LazyThreadSafetyMode.PUBLICATION) { normalize(name) }
        fun hasWordStarting(w: String) = norm.startsWith(w) || norm.contains(" $w")
    }
    private val cityCache = ConcurrentHashMap<String, List<CityRec>>()

    private fun citiesOf(id: String, db: SQLiteDatabase): List<CityRec> = cityCache.getOrPut(id) {
        runCatching {
            val out = ArrayList<CityRec>()
            db.rawQuery("SELECT name, detail, lat, lon FROM places WHERE kind = 'city'", null).use { c ->
                while (c.moveToNext()) {
                    val d = c.getString(1) ?: ""
                    out += CityRec(c.getString(0), c.getDouble(2), c.getDouble(3),
                        if (d.contains("Ville")) 0 else if (d.contains("Village")) 1 else 2, d)
                }
            }
            out as List<CityRec>
        }.getOrDefault(emptyList())
    }

    /** Emprise d'une carte d'après ses localités (+ 0,1°), calculée une fois. */
    private val boxes = ConcurrentHashMap<String, DoubleArray>()
    private fun covers(id: String, db: SQLiteDatabase, p: LatLon): Boolean {
        val b = boxes.getOrPut(id) {
            val cs = citiesOf(id, db)
            if (cs.isEmpty()) doubleArrayOf(-90.0, 90.0, -180.0, 180.0)
            else doubleArrayOf(cs.minOf { it.lat } - 0.1, cs.maxOf { it.lat } + 0.1, cs.minOf { it.lon } - 0.1, cs.maxOf { it.lon } + 0.1)
        }
        return p.lat in b[0]..b[1] && p.lon in b[2]..b[3]
    }

    /**
     * Villes dont le nom contient chaque mot saisi en début de mot (« st aff » ne trouve rien, « saint aff » trouve
     * Saint-Affrique). En mémoire : instantané, alors que la recherche plein texte filtrée sur les villes devait
     * parcourir toutes les adresses correspondantes (jusqu'à une minute sur une grande région).
     */
    private fun citySearch(id: String, db: SQLiteDatabase, tokens: List<String>, near: LatLon?, limit: Int): List<Place> {
        val t = tokens.map { normalize(it) }.filter { it.isNotEmpty() }
        if (t.isEmpty()) return emptyList()
        return citiesOf(id, db).asSequence()
            .filter { c -> t.all { w -> c.hasWordStarting(w) } }
            .sortedWith(compareBy({ c -> if (c.norm == t.joinToString(" ")) 0 else 1 }, { it.rank }))
            .take(limit)
            .map { c -> row(c.name, c.detail, "city", null, c.lat, c.lon, near) }
            .toList()
    }

    /**
     * Ville proche d'un point (péage, étape) : une ville à moins de 15 km de préférence,
     * sinon un village à moins de 6 km, sinon la localité la plus proche à moins de 3 km.
     */
    fun nearestCity(p: LatLon): String? {
        var best: String? = null; var bestScore = Double.MAX_VALUE
        for ((id, db) in dbs) for (c in citiesOf(id, db)) {
            if (kotlin.math.abs(c.lat - p.lat) > 0.15 || kotlin.math.abs(c.lon - p.lon) > 0.22) continue
            val d = Geo.distance(p, LatLon(c.lat, c.lon))
            val limit = when (c.rank) { 0 -> 15_000.0; 1 -> 6_000.0; else -> 3_000.0 }
            if (d > limit) continue
            // Une ville un peu plus loin vaut mieux qu'un hameau tout près (on parle de « péage de Toulouse »)
            val score = d * when (c.rank) { 0 -> 1.0; 1 -> 2.5; else -> 5.0 }
            if (score < bestScore) { bestScore = score; best = c.name }
        }
        return best
    }

    /**
     * Adresse la plus proche d'un point (« 210 Avenue Jean Chaubet, 31500 Toulouse »), à moins de [maxMeters].
     * Les adresses n'ont pas de catégorie : la requête profite de l'index (category, lat, lon).
     */
    fun nearestAddress(p: LatLon, maxMeters: Double = 150.0): String? {
        val dLat = maxMeters / 111_320.0
        val dLon = maxMeters / (111_320.0 * cos(Math.toRadians(p.lat)).coerceAtLeast(0.1))
        var best: String? = null; var bestD = maxMeters
        for ((id, db) in dbs) runCatching {
            // Seulement les cartes qui couvrent ce point (toutes les régions peuvent être installées)
            if (!covers(id, db, p)) return@runCatching
            db.rawQuery(
                """SELECT name, detail, lat, lon FROM places
                   WHERE category IS NULL AND lat BETWEEN ? AND ? AND lon BETWEEN ? AND ? AND kind = 'address' LIMIT 500""",
                arrayOf("${p.lat - dLat}", "${p.lat + dLat}", "${p.lon - dLon}", "${p.lon + dLon}"),
            ).use { c ->
                while (c.moveToNext()) {
                    val d = Geo.distance(p, LatLon(c.getDouble(2), c.getDouble(3)))
                    if (d <= bestD) { bestD = d; best = listOf(c.getString(0), c.getString(1) ?: "").filter { it.isNotBlank() }.joinToString(", ") }
                }
            }
        }
        return best
    }

    /** Points d'intérêt d'une catégorie autour d'une position. */
    fun nearby(category: PoiCategory, center: LatLon, radiusMeters: Double = 5_000.0, limit: Int = 50): List<Place> {
        val dLat = radiusMeters / 111_320.0
        val dLon = radiusMeters / (111_320.0 * cos(Math.toRadians(center.lat)).coerceAtLeast(0.1))
        val out = ArrayList<Place>()
        for (db in dbs.values) {
            runCatching {
                db.rawQuery(
                    """SELECT name, detail, kind, category, lat, lon FROM places
                       WHERE category = ? AND lat BETWEEN ? AND ? AND lon BETWEEN ? AND ? LIMIT 2000""",
                    arrayOf(category.code, "${center.lat - dLat}", "${center.lat + dLat}", "${center.lon - dLon}", "${center.lon + dLon}"),
                ).use { c ->
                    while (c.moveToNext()) out += row(c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getDouble(4), c.getDouble(5), center)
                }
            }
        }
        return out.filter { (it.distanceMeters ?: 0.0) <= radiusMeters }.sortedBy { it.distanceMeters }.take(limit)
    }

    private fun row(name: String, detail: String?, kind: String, cat: String?, lat: Double, lon: Double, near: LatLon?): Place {
        val loc = LatLon(lat, lon)
        val k = PlaceKind.of(kind)
        return Place(
            name = name,
            detail = detail ?: "",
            kind = k,
            category = if (k == PlaceKind.POI) PoiCategory.of(cat) else null,
            location = loc,
            distanceMeters = near?.let { Geo.distance(it, loc) },
        )
    }

    companion object {
        private val COUNTRIES = mapOf(
            "belgique" to "Belgique", "luxembourg" to "Luxembourg", "suisse" to "Suisse", "monaco" to "Monaco",
            "andorre" to "Andorre", "portugal" to "Portugal", "espagne" to "Espagne", "italie" to "Italie", "pays-bas" to "Pays-Bas",
        )
        /** Version d'un index de recherche (table meta) ; 1 = index d'avant la 1.2 (sans table meta). */
        fun versionOf(file: File): Int = if (!file.exists()) 0 else runCatching {
            SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                runCatching { db.rawQuery("SELECT value FROM meta WHERE key = 'version'", null).use { c -> if (c.moveToFirst()) c.getString(0).toInt() else 1 } }
                    .getOrDefault(1)
            }
        }.getOrDefault(1)

        /** Pays d'une région installée (toutes les autres régions sont françaises, outre-mer compris). */
        fun countryOf(regionId: String): String = COUNTRIES[regionId] ?: if (regionId.startsWith("de-")) "Allemagne" else "France"

        fun normalize(s: String): String = TextNormalize.normalize(s)
    }
}

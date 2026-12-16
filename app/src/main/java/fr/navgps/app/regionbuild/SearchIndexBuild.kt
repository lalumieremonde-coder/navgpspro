package fr.navgps.app.regionbuild

import com.carrotsearch.hppc.LongHashSet
import com.carrotsearch.hppc.LongLongHashMap
import com.graphhopper.reader.ReaderElement
import com.graphhopper.reader.ReaderNode
import com.graphhopper.reader.ReaderRelation
import com.graphhopper.reader.ReaderWay
import com.graphhopper.reader.osm.OSMInputFile
import java.io.File
import java.util.zip.GZIPInputStream
import kotlin.math.cos

/** Destination des entrées de l'index (SQLite sur le téléphone, liste en mémoire dans les tests). */
interface SearchSink {
    fun add(name: String, detail: String, kind: String, category: String?, lat: Double, lon: Double, extra: String = "")
}

/**
 * Construction de l'index de recherche (localités, rues, adresses, lieux) à partir d'un .osm.pbf
 * et, en France, des fichiers de la Base Adresse Nationale. Portage de tools/build_search_index.py.
 */
class SearchIndexBuild(
    private val pbf: File,
    private val banFiles: List<File>,
    private val sink: SearchSink,
    /**
     * Adresses BAN déjà connues (mise à jour d'une région : reprises de l'ancien index au lieu d'être retéléchargées) :
     * appelle f(numéro, voie, code postal, commune, lat, lon) pour chacune.
     */
    private val banRecords: ((f: (String, String, String, String, Double, Double) -> Unit) -> Unit)? = null,
    /** Rues de l'ancien index (nom, détail, lat, lon), gardées si la nouvelle construction ne les retrouve pas (voies sans numéro). */
    private val oldStreets: ((f: (String, String, Double, Double) -> Unit) -> Unit)? = null,
) {
    private val hasBan get() = banFiles.isNotEmpty() || banRecords != null
    var onProgress: ((phase: String, fraction: Float) -> Unit)? = null
    var stats = ""; private set

    private class PlaceRec(val name: String, val kind: String, val pc: String, val lat: Double, val lon: Double)

    private val places = ArrayList<PlaceRec>()
    private val wantedNodes = LongHashSet()
    private val coords = LongLongHashMap()
    private val streetNames = ArrayList<String>()
    private val streetNameIdx = HashMap<String, Int>()
    private val streetRefs = ArrayList<Long>() // paires (indice du nom, nœud)
    private val wayTags = ArrayList<Pair<Map<String, String>, Long>>() // lieux/adresses portés par des chemins : (tags, nœud)
    private var nPoi = 0; private var nAddr = 0
    /** Lieux dessinés comme relations (grands sites : universités, hôpitaux, musées…) : chemin extérieur -> étiquettes. */
    private val relationWays = HashMap<Long, Map<String, String>>()

    fun run() {
        // Passe 1 : chemins (rues nommées, bâtiments/lieux) -> nœuds dont il faut la position ; relations de lieux
        read { e ->
            if (e is ReaderRelation) {
                if (!e.hasTag("name") || POI_WAY_KEYS.none { e.hasTag(it) }) return@read
                val t = e.getTag("type", "")
                if (t != "multipolygon" && t != "site") return@read
                val way = e.members.firstOrNull { it.type == ReaderRelation.Member.WAY && (it.role == "outer" || it.role.isEmpty() || t == "site") } ?: return@read
                val tags = HashMap<String, String>()
                for (k in KEEP_KEYS) e.getTag(k, null as String?)?.let { tags[k] = it }
                if (poiCategory(tags) != null) relationWays.putIfAbsent(way.ref, tags)
            } else if (e is ReaderWay) {
                val nodes = e.nodes
                if (nodes.size() == 0) return@read
                val mid = nodes.get(nodes.size() / 2)
                val hw = e.getTag("highway", null as String?); val name = e.getTag("name", null as String?)
                if (hw != null && name != null && hw !in IGNORED_HW) {
                    val idx = streetNameIdx.getOrPut(name) { streetNames += name; streetNames.size - 1 }
                    streetRefs += idx.toLong(); streetRefs += mid
                    wantedNodes.add(mid)
                } else if (POI_WAY_KEYS.any { e.hasTag(it) }) {
                    val tags = HashMap<String, String>()
                    for (k in KEEP_KEYS) e.getTag(k, null as String?)?.let { tags[k] = it }
                    if (tags.containsKey("name") || (!hasBan && tags.containsKey("addr:housenumber"))) {
                        wayTags += tags to mid; wantedNodes.add(mid)
                    }
                }
            }
        }
        // Passe 1 bis (s'il y a des relations de lieux) : un nœud de leur chemin extérieur
        if (relationWays.isNotEmpty()) {
            onProgress?.invoke("Grands sites", 0.3f)
            read { e ->
                if (e is ReaderWay) relationWays[e.id]?.let { tags ->
                    val nodes = e.nodes
                    if (nodes.size() > 0) { val mid = nodes.get(nodes.size() / 2); wayTags += tags to mid; wantedNodes.add(mid) }
                }
            }
        }
        onProgress?.invoke("Lieux", 0.4f)
        // Passe 2 : nœuds (localités, lieux, adresses) + positions des nœuds retenus
        val pending = ArrayList<Triple<Map<String, String>, Double, Double>>()
        read { e ->
            if (e is ReaderNode) {
                if (wantedNodes.contains(e.id)) coords.put(e.id, pack(e.lat, e.lon))
                if (e.tags.isNotEmpty()) {
                    @Suppress("UNCHECKED_CAST")
                    val t = (e.tags as Map<String, Any>).mapValues { it.value.toString() }
                    if (isInteresting(t)) pending += Triple(t.filterKeys { it in KEEP_KEYS }, e.lat, e.lon)
                }
            }
        }
        for ((t, w) in wayTags) {
            val c = if (coords.containsKey(w)) coords.get(w) else continue
            pending += Triple(t, unpackLat(c), unpackLon(c))
        }
        // Localités d'abord (pour rattacher rues et lieux à la plus proche)
        val others = ArrayList<Triple<Map<String, String>, Double, Double>>()
        for (p in pending) {
            val t = p.first
            val name = t["name:fr"] ?: t["name"]
            val place = t["place"]
            if (name != null && place in PLACE_KINDS) places += PlaceRec(name, place!!, t["addr:postcode"] ?: t["postal_code"] ?: "", p.second, p.third)
            else others += p
        }
        val grid = Grid()
        for (p in places) grid.add(p.lat, p.lon, p.name, WEIGHT[p.kind] ?: 1.0)
        for (p in places) {
            val label = when (p.kind) { "city", "town" -> "Ville"; "village" -> "Village"; else -> "" }
            sink.add(p.name, listOf(p.pc, label).filter { it.isNotEmpty() }.joinToString(" "), "city", null, p.lat, p.lon)
        }
        onProgress?.invoke("Rues", 0.55f)

        // Rues OSM regroupées par nom + localité
        val seen = HashSet<String>()
        val acc = HashMap<Long, DoubleArray>() // clé (nom, localité) -> somme lat, somme lon, n
        val cityIds = HashMap<String, Int>(); val cityNames = ArrayList<String>()
        var i = 0
        while (i < streetRefs.size) {
            val nameIdx = streetRefs[i].toInt(); val node = streetRefs[i + 1]; i += 2
            if (!coords.containsKey(node)) continue
            val c = coords.get(node); val lat = unpackLat(c); val lon = unpackLon(c)
            val city = grid.nearest(lat, lon)
            val cid = cityIds.getOrPut(city) { cityNames += city; cityNames.size - 1 }
            val key = (nameIdx.toLong() shl 32) or cid.toLong()
            val a = acc.getOrPut(key) { DoubleArray(3) }
            a[0] += lat; a[1] += lon; a[2] += 1.0
        }
        for ((key, a) in acc) {
            val name = streetNames[(key ushr 32).toInt()]; val city = cityNames[(key and 0xffffffffL).toInt()]
            sink.add(name, city, "street", null, a[0] / a[2], a[1] / a[2])
            seen += fr.navgps.app.search.TextNormalize.normalize(name) + "|" + fr.navgps.app.search.TextNormalize.normalize(city)
        }
        val nStreets = acc.size

        // Adresses BAN (France) ou OSM
        var nBan = 0
        if (hasBan) {
            onProgress?.invoke("Adresses", 0.65f)
            val streetsBan = HashMap<String, DoubleArray>()
            val onBan = { num: String, voie: String, cp: String, commune: String, lat: Double, lon: Double ->
                val detail = "$cp $commune".trim()
                if (num.isNotEmpty()) { sink.add("$num $voie", detail, "address", null, lat, lon); nBan++ }
                val a = streetsBan.getOrPut("$voie\u0000$cp\u0000$commune") { DoubleArray(3) }
                a[0] += lat; a[1] += lon; a[2] += 1.0
            }
            for (f in banFiles) readBan(f, onBan)
            banRecords?.invoke(onBan)
            for ((k, a) in streetsBan) {
                val (voie, cp, commune) = k.split('\u0000')
                if (!seen.add(fr.navgps.app.search.TextNormalize.normalize(voie) + "|" + fr.navgps.app.search.TextNormalize.normalize(commune))) continue
                sink.add(voie, "$cp $commune".trim(), "street", null, a[0] / a[2], a[1] / a[2])
            }
        }
        // Rues de l'ancien index absentes de la nouvelle construction (voies BAN sans numéro…)
        oldStreets?.invoke { name, detail, lat, lon ->
            val city = detail.substringAfter(' ', detail).takeIf { detail.take(5).all { it.isDigit() } } ?: detail
            if (seen.add(fr.navgps.app.search.TextNormalize.normalize(name) + "|" + fr.navgps.app.search.TextNormalize.normalize(city))) sink.add(name, detail, "street", null, lat, lon)
        }
        onProgress?.invoke("Lieux", 0.9f)
        // Lieux (POI) et adresses OSM
        for ((t, lat, lon) in others) {
            val name = t["name:fr"] ?: t["name"]
            val hn = t["addr:housenumber"]; val st = t["addr:street"]
            if (!hasBan && hn != null && st != null) {
                val city = t["addr:city"]?.takeIf { it.isNotEmpty() } ?: grid.nearest(lat, lon)
                sink.add("$hn $st", "${t["addr:postcode"] ?: ""} $city".trim(), "address", null, lat, lon); nAddr++
            }
            if (name != null) {
                val c = poiCategory(t) ?: continue
                val label = labelFor(c, t)
                val city = t["addr:city"]?.takeIf { it.isNotBlank() } ?: grid.nearest(lat, lon)
                // Autres noms (marque, exploitant, nom officiel) : « La Poste », « Carrefour », « CHU »…
                val extra = listOfNotNull(label, t["brand"], t["operator"], t["alt_name"], t["official_name"], t["short_name"], t["addr:street"])
                    .filter { it != name }.distinct().joinToString(" ")
                sink.add(name, listOf(label, city).filter { it.isNotEmpty() }.joinToString(" · "), "poi", c.first, lat, lon, extra)
                nPoi++
            }
        }
        stats = "${places.size} localités, $nStreets rues, ${if (nBan > 0) nBan else nAddr} adresses, $nPoi lieux"
    }

    private fun isInteresting(t: Map<String, String>): Boolean =
        t.containsKey("place") || (!hasBan && t.containsKey("addr:housenumber")) ||
            (t.containsKey("name") && (POI_WAY_KEYS.any { t.containsKey(it) } || t.containsKey("railway")))

    private fun read(f: (ReaderElement) -> Unit) {
        OSMInputFile(pbf).setWorkerThreads(2).open().use { input ->
            while (true) f(input.next ?: break)
        }
    }

    private fun readBan(file: File, f: (String, String, String, String, Double, Double) -> Unit) {
        val stream = file.inputStream().buffered(1 shl 16).let { if (file.name.endsWith(".gz")) GZIPInputStream(it, 1 shl 16) else it }
        stream.bufferedReader(Charsets.UTF_8).use { r ->
            val header = r.readLine()?.split(';') ?: return
            fun col(n: String) = header.indexOf(n)
            val iNum = col("numero"); val iRep = col("rep"); val iVoie = col("nom_voie"); val iCp = col("code_postal")
            val iCom = col("nom_commune"); val iLon = col("lon"); val iLat = col("lat")
            require(iVoie >= 0 && iLat >= 0 && iLon >= 0) { "Fichier BAN inattendu : ${file.name}" }
            while (true) {
                val line = r.readLine() ?: break
                val v = line.split(';')
                if (v.size <= maxOf(iLat, iLon)) continue
                val lat = v[iLat].toDoubleOrNull() ?: continue
                val lon = v[iLon].toDoubleOrNull() ?: continue
                val num = (v.getOrNull(iNum) ?: "") + (v.getOrNull(iRep) ?: "")
                f(num, v[iVoie], v.getOrNull(iCp) ?: "", v.getOrNull(iCom) ?: "", lat, lon)
            }
        }
    }

    private class Grid(val cell: Double = 0.05) {
        private val g = HashMap<Long, ArrayList<Any>>()
        private fun key(i: Int, j: Int) = (i.toLong() shl 32) or (j.toLong() and 0xffffffffL)
        fun add(lat: Double, lon: Double, name: String, w: Double) {
            g.getOrPut(key((lat / cell).toInt(), (lon / cell).toInt())) { ArrayList() }.add(arrayOf<Any>(lat, lon, name, w))
        }
        fun nearest(lat: Double, lon: Double, rings: Int = 3): String {
            val ci = (lat / cell).toInt(); val cj = (lon / cell).toInt()
            var best = ""; var bd = Double.MAX_VALUE
            val k = cos(Math.toRadians(lat))
            for (di in -rings..rings) for (dj in -rings..rings) {
                for (o in g[key(ci + di, cj + dj)] ?: continue) {
                    val a = o as Array<*>
                    val dl = (a[0] as Double) - lat; val dn = ((a[1] as Double) - lon) * k
                    val w = (dl * dl + dn * dn) / ((a[3] as Double) * (a[3] as Double))
                    if (w < bd) { bd = w; best = a[2] as String }
                }
            }
            return best
        }
    }

    companion object {
        private fun pack(lat: Double, lon: Double): Long =
            (Math.round(lat * 1e7).toInt().toLong() shl 32) or (Math.round(lon * 1e7).toInt().toLong() and 0xffffffffL)
        private fun unpackLat(v: Long) = (v shr 32).toInt() / 1e7
        private fun unpackLon(v: Long) = v.toInt() / 1e7

        private val IGNORED_HW = setOf("bus_stop", "platform", "proposed", "construction")
        /** Version de l'index (table meta) : 2 = lieux publics, enseignement, entreprises, grands sites. */
        const val VERSION = 3 // 3 = parkings décrits (payant/gratuit, souterrain, à étages, en voirie, privé)
        private val POI_WAY_KEYS = listOf("building", "amenity", "tourism", "leisure", "historic", "shop", "office", "craft", "healthcare", "aeroway", "man_made", "natural")
        private val KEEP_KEYS = listOf("name", "name:fr", "place", "addr:housenumber", "addr:street", "addr:city", "addr:postcode",
            "postal_code", "amenity", "tourism", "historic", "shop", "leisure", "railway", "highway", "office", "craft", "healthcare",
            "aeroway", "man_made", "natural", "brand", "operator", "alt_name", "official_name", "short_name", "building", "sport",
            // Parkings : payant ou gratuit, souterrain, à étages, en plein air, en bordure de rue, accès
            "fee", "parking", "covered", "access")

        /**
         * « Parking souterrain, payant », « Parking en plein air, gratuit », « Parking privé »… d'après les étiquettes OSM
         * parking=*, covered=*, fee=*, access=*. Le téléphone relit ces mots (ParkingPicker.describe).
         */
        fun parkingLabel(t: Map<String, String>): String {
            val kind = when (t["parking"]) {
                "underground" -> "souterrain"
                "multi-storey" -> "à étages"
                "rooftop" -> "sur le toit"
                "surface" -> if (t["covered"] == "yes") "couvert" else "en plein air"
                "street_side", "lane", "on_street", "layby" -> "en bordure de rue"
                "carports", "garage_boxes" -> "couvert"
                else -> if (t["covered"] == "yes") "couvert" else null
            }
            val fee = t["fee"]?.lowercase()
            val price = when {
                fee == null -> null
                fee == "no" -> "gratuit"
                fee == "yes" || fee.startsWith("mo-") || fee.contains(":") -> "payant"
                else -> null
            }
            val access = when (t["access"]) { "private", "no" -> "privé"; "customers" -> "réservé aux clients"; else -> null }
            return listOfNotNull("Parking" + (kind?.let { " $it" } ?: ""), access, price).joinToString(", ")
        }

        private fun labelFor(c: Pair<String, String>, t: Map<String, String>): String =
            if (c.second == "parking") parkingLabel(t) else LABELS[c.second] ?: when {
            c.first == "shop" -> "Commerce"
            c.first == "business" && t.containsKey("craft") -> "Artisan"
            c.first == "business" -> "Entreprise"
            c.first == "education" -> "Établissement scolaire"
            c.first == "public" -> "Service public"
            c.first == "health" -> "Santé"
            c.first == "monument" -> "Site"
            else -> ""
        }
        private val PLACE_KINDS = setOf("city", "town", "village", "hamlet", "suburb", "quarter", "neighbourhood", "locality", "isolated_dwelling")
        private val WEIGHT = mapOf("city" to 6.0, "town" to 4.0, "suburb" to 2.5, "village" to 2.0, "quarter" to 1.5)

        fun poiCategory(t: Map<String, String>): Pair<String, String>? {
            val a = t["amenity"]; val tr = t["tourism"]; val h = t["historic"]
            val s = t["shop"]; val l = t["leisure"]; val r = t["railway"]
            return when {
                a in setOf("restaurant", "fast_food", "food_court", "biergarten") -> "restaurant" to a!!
                a in setOf("cafe", "bar", "pub", "ice_cream") -> "cafe" to a!!
                tr in setOf("museum", "gallery") || a == "arts_centre" -> "museum" to (tr ?: a!!)
                h != null || tr in setOf("attraction", "viewpoint", "artwork", "theme_park", "zoo") || a == "place_of_worship" -> "monument" to (h ?: tr ?: a!!)
                a == "fuel" -> "fuel" to a
                a == "charging_station" -> "charging" to a
                a == "parking" -> "parking" to a
                tr in setOf("hotel", "motel", "guest_house", "hostel", "camp_site", "chalet", "apartment") -> "hotel" to tr!!
                a in setOf("hospital", "clinic", "pharmacy", "doctors", "dentist", "veterinary") -> "health" to a!!
                t["healthcare"] != null -> "health" to t["healthcare"]!!
                a in setOf("school", "college", "university", "kindergarten", "music_school", "language_school", "driving_school", "training") ->
                    "education" to a!!
                a in setOf("townhall", "post_office", "police", "courthouse", "fire_station", "library", "community_centre", "social_facility",
                    "public_building", "embassy", "prison", "social_centre", "job_centre", "tax_office", "post_depot") -> "public" to a!!
                t["office"] in setOf("government", "administrative", "employment_agency", "tax", "diplomatic") -> "public" to t["office"]!!
                a in setOf("theatre", "cinema", "concert_hall", "conference_centre", "events_venue", "exhibition_centre", "casino", "nightclub") -> "culture" to a!!
                l in setOf("stadium", "sports_centre", "swimming_pool", "golf_course", "ice_rink", "water_park", "marina") -> "sport" to l!!
                t["aeroway"] in setOf("aerodrome", "terminal") -> "transport" to t["aeroway"]!!
                t["natural"] in setOf("peak", "volcano", "cave_entrance", "waterfall", "arch", "glacier") -> "park" to t["natural"]!!
                t["man_made"] in setOf("lighthouse", "windmill", "watermill", "tower", "bridge", "observatory") && t["name"] != null -> "monument" to t["man_made"]!!
                l in setOf("park", "garden", "nature_reserve") -> "park" to l!!
                r in setOf("station", "halt") || a in setOf("bus_station", "ferry_terminal") -> "transport" to (r ?: a!!)
                s != null -> "shop" to s
                a in setOf("marketplace", "bank", "car_rental", "car_wash", "toilets", "place_of_mourning", "crematorium", "grave_yard") -> "other" to a!!
                t["office"] != null -> "business" to t["office"]!!
                t["craft"] != null -> "business" to t["craft"]!!
                a in setOf("townhall", "library", "theatre", "cinema", "post_office", "police", "school", "university") -> "other" to a!!
                else -> null
            }
        }

        val LABELS = mapOf(
            "restaurant" to "Restaurant", "fast_food" to "Restauration rapide", "cafe" to "Café", "bar" to "Bar", "pub" to "Pub",
            "museum" to "Musée", "gallery" to "Galerie", "castle" to "Château", "monument" to "Monument", "memorial" to "Mémorial",
            "place_of_worship" to "Lieu de culte", "viewpoint" to "Point de vue", "attraction" to "Attraction", "fuel" to "Station-service",
            "charging_station" to "Borne de recharge", "parking" to "Parking", "hotel" to "Hôtel", "camp_site" to "Camping",
            "hospital" to "Hôpital", "pharmacy" to "Pharmacie", "park" to "Parc", "garden" to "Jardin", "station" to "Gare",
            "townhall" to "Mairie", "library" to "Bibliothèque", "theatre" to "Théâtre", "cinema" to "Cinéma", "supermarket" to "Supermarché",
            "bakery" to "Boulangerie", "post_office" to "Bureau de poste", "zoo" to "Zoo", "archaeological_site" to "Site archéologique",
            // Services publics
            "police" to "Police / gendarmerie", "courthouse" to "Tribunal", "fire_station" to "Caserne de pompiers",
            "community_centre" to "Salle municipale", "social_facility" to "Établissement social", "embassy" to "Ambassade",
            "prison" to "Prison", "government" to "Administration", "administrative" to "Administration", "employment_agency" to "Agence pour l'emploi",
            "tax" to "Impôts", "tax_office" to "Impôts", "job_centre" to "Agence pour l'emploi", "public_building" to "Bâtiment public",
            // Enseignement
            "school" to "École", "college" to "Lycée / collège", "university" to "Université", "kindergarten" to "École maternelle",
            "music_school" to "École de musique", "language_school" to "École de langues", "driving_school" to "Auto-école", "training" to "Formation",
            // Culture, sport, santé
            "concert_hall" to "Salle de concert", "conference_centre" to "Centre de congrès", "events_venue" to "Salle d'événements",
            "exhibition_centre" to "Parc des expositions", "casino" to "Casino", "nightclub" to "Discothèque",
            "stadium" to "Stade", "sports_centre" to "Centre sportif", "swimming_pool" to "Piscine", "golf_course" to "Golf",
            "ice_rink" to "Patinoire", "water_park" to "Parc aquatique", "marina" to "Port de plaisance",
            "clinic" to "Clinique", "doctors" to "Médecin", "dentist" to "Dentiste", "veterinary" to "Vétérinaire",
            "physiotherapist" to "Kinésithérapeute", "laboratory" to "Laboratoire",
            // Entreprises et artisans
            "company" to "Entreprise", "insurance" to "Assurance", "estate_agent" to "Agence immobilière", "lawyer" to "Avocat",
            "notary" to "Notaire", "accountant" to "Expert-comptable", "it" to "Informatique", "association" to "Association",
            "architect" to "Architecte", "financial" to "Finance", "travel_agent" to "Agence de voyages", "ngo" to "Association",
            "telecommunication" to "Télécommunications", "logistics" to "Logistique", "energy_supplier" to "Énergie",
            "electrician" to "Électricien", "plumber" to "Plombier", "carpenter" to "Menuisier", "winery" to "Domaine viticole",
            "brewery" to "Brasserie", "builder" to "Maçon", "painter" to "Peintre", "gardener" to "Paysagiste", "photographer" to "Photographe",
            // Commerces
            "convenience" to "Supérette", "butcher" to "Boucherie", "clothes" to "Vêtements", "hairdresser" to "Coiffeur",
            "car_repair" to "Garage", "car" to "Concessionnaire", "hardware" to "Quincaillerie", "doityourself" to "Bricolage",
            "florist" to "Fleuriste", "optician" to "Opticien", "books" to "Librairie", "mall" to "Centre commercial",
            "department_store" to "Grand magasin", "pastry" to "Pâtisserie", "chemist" to "Droguerie", "beauty" to "Institut de beauté",
            "shoes" to "Chaussures", "sports" to "Sport", "furniture" to "Meubles", "electronics" to "Électronique", "mobile_phone" to "Téléphonie",
            "tobacco" to "Tabac", "newsagent" to "Presse", "garden_centre" to "Jardinerie", "wine" to "Cave à vin", "cheese" to "Fromagerie",
            "greengrocer" to "Primeur", "jewelry" to "Bijouterie", "toys" to "Jouets", "pet" to "Animalerie", "laundry" to "Laverie",
            "bank" to "Banque", "car_rental" to "Location de voitures", "car_wash" to "Lavage auto", "toilets" to "Toilettes",
            // Autres sites
            "aerodrome" to "Aéroport", "terminal" to "Aérogare", "peak" to "Sommet", "volcano" to "Volcan", "cave_entrance" to "Grotte",
            "waterfall" to "Cascade", "arch" to "Arche naturelle", "glacier" to "Glacier", "lighthouse" to "Phare", "windmill" to "Moulin à vent",
            "watermill" to "Moulin à eau", "tower" to "Tour", "bridge" to "Pont", "observatory" to "Observatoire",
            "ruins" to "Ruines", "church" to "Église", "fort" to "Fort", "manor" to "Manoir", "abbey" to "Abbaye", "theme_park" to "Parc d'attractions",
            "nature_reserve" to "Réserve naturelle", "halt" to "Halte ferroviaire", "bus_station" to "Gare routière", "ferry_terminal" to "Gare maritime",
            "marketplace" to "Marché", "grave_yard" to "Cimetière", "artwork" to "Œuvre d'art", "arts_centre" to "Centre culturel",
        )
    }
}

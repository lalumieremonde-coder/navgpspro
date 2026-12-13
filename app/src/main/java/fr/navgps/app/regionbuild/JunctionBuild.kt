package fr.navgps.app.regionbuild

import com.carrotsearch.hppc.LongHashSet
import com.carrotsearch.hppc.LongLongHashMap
import com.graphhopper.reader.ReaderNode
import com.graphhopper.reader.ReaderWay
import com.graphhopper.reader.osm.OSMInputFile
import fr.navgps.app.core.Geo
import fr.navgps.app.core.LatLon
import java.io.File

/** Destination des données de carrefours (SQLite sur le téléphone, liste en mémoire dans les tests). */
fun interface JunctionSink {
    /**
     * [kind] = « lanes » : voies à l'approche du point (fin du tronçon), [bearing] = sens d'arrivée ;
     * [kind] = « dest » : panneau de direction au départ du tronçon, [bearing] = sens de sortie.
     * [kind] = « camera », « fuel », « services », « rest_area » : radar, station, aire (bearing sans objet).
     * [kind] = « toll » : point d'une route à péage (tous les 120 m au plus), [bearing] = sens de la route ;
     * [kind] = « toll_booth » : barrière de péage.
     */
    fun add(kind: String, lat: Double, lon: Double, bearing: Double, value: String)
}

/**
 * Extraction, depuis le .osm.pbf, des voies de circulation (turn:lanes) et des directions
 * indiquées sur les panneaux (destination, destination:ref) pour le guidage :
 * schéma des voies à la Sygic et « au rond-point, prenez la 2e sortie, direction Toulouse ».
 */
class JunctionBuild(private val pbf: File, private val sink: JunctionSink) {
    var onProgress: ((Float) -> Unit)? = null
    var stats = ""; private set

    private class Rec(val kind: String, val atEnd: Boolean, val value: String, val a: Long, val b: Long)

    fun run() {
        val recs = ArrayList<Rec>()
        val tolls = ArrayList<LongArray>()
        val wanted = LongHashSet()
        // Aires (services, repos) : tracé complet pour le centre, nom et services déclarés sur l'aire
        class Area(val kind: String, val name: String, var flags: String, val ids: LongArray?, var at: LatLon?)
        val areas = ArrayList<Area>()
        // Équipements isolés (toilettes, restaurant, tables, station) rattachés ensuite à l'aire la plus proche
        val amenities = ArrayList<Pair<LatLon, Char>>()
        // Passe 1 : tronçons routiers portant des voies ou des directions
        read { e ->
            if (e !is ReaderWay) return@read
            for (f in amenityFlags { k -> e.getTag(k, null as String?) }) {
                if (e.nodes.size() > 0) { wanted.add(e.nodes.get(0)); recs += Rec("amenity:$f", false, "", e.nodes.get(0), e.nodes.get(0)) }
            }
            poiKind(e.getTag("highway", null as String?), e.getTag("amenity", null as String?))?.let { kind ->
                val nodes = e.nodes
                if (kind == "services" || kind == "rest_area") {
                    val ids = LongArray(nodes.size()) { nodes.get(it) }
                    ids.forEach { wanted.add(it) }
                    areas += Area(kind, poiName({ k, d -> e.getTag(k, d) }, kind), ownFlags { k -> e.getTag(k, null as String?) }, ids, null)
                    return@read
                }
                if (nodes.size() >= 2) {
                    recs += Rec(kind, false, poiValue({ k, d -> e.getTag(k, d) }, kind), nodes.get(0), nodes.get(1))
                    wanted.add(nodes.get(0)); wanted.add(nodes.get(1))
                }
                return@read
            }
            val hw = e.getTag("highway", null as String?) ?: return@read
            if (hw !in DRIVABLE) return@read
            val nodes = e.nodes
            val n = nodes.size()
            if (n < 2) return@read
            val first = nodes.get(0); val second = nodes.get(1)
            val last = nodes.get(n - 1); val beforeLast = nodes.get(n - 2)
            val oneway = e.getTag("oneway", "") in setOf("yes", "1", "true") || e.getTag("junction", "") == "roundabout" ||
                hw == "motorway" || hw == "motorway_link"
            val reverse = e.getTag("oneway", "") == "-1"
            fun tag(k: String) = e.getTag(k, null as String?)?.trim()?.takeIf { it.isNotEmpty() }
            val before = recs.size

            // Routes à péage : toute la géométrie, pour estimer les kilomètres payants d'un trajet
            if (tag("toll") == "yes") {
                val ids = LongArray(n) { nodes.get(it) }
                tolls += ids
                ids.forEach { wanted.add(it) }
            }

            // Voies : à l'approche de la fin du tronçon (sens de saisie), ou du début (sens inverse)
            val fwdLanes = tag("turn:lanes:forward") ?: if (oneway || reverse) tag("turn:lanes") else null
            val bwdLanes = tag("turn:lanes:backward")
            if (fwdLanes != null && !reverse) recs += Rec("lanes", true, fwdLanes, beforeLast, last)
            if (reverse && tag("turn:lanes") != null) recs += Rec("lanes", false, tag("turn:lanes")!!, second, first)
            if (bwdLanes != null && !oneway) recs += Rec("lanes", false, bwdLanes, second, first)

            // Directions : au début du tronçon dans le sens de circulation
            val fwdDest = dest(::tag, "") ?: dest(::tag, ":forward")
            val bwdDest = dest(::tag, ":backward")
            if (fwdDest != null && !reverse) recs += Rec("dest", false, fwdDest, first, second)
            if (reverse && fwdDest != null) recs += Rec("dest", true, fwdDest, last, beforeLast)
            if (bwdDest != null && !oneway) recs += Rec("dest", true, bwdDest, last, beforeLast)
            if (recs.size > before) { wanted.add(first); wanted.add(second); wanted.add(last); wanted.add(beforeLast) }
        }
        onProgress?.invoke(0.5f)
        // Passe 2 : positions des nœuds utiles
        val coords = LongLongHashMap(wanted.size() * 2)
        var nPoi = 0
        // Stations-service et bornes de recharge : fusionnées à la fin (borne à côté d'une station = « E » sur la station)
        val stations = ArrayList<Station>()
        read { e ->
            if (e !is ReaderNode) return@read
            if (wanted.contains(e.id)) coords.put(e.id, pack(e.lat, e.lon))
            if (e.hasTags() && e.getTag("barrier", "") == "toll_booth") {
                sink.add("toll_booth", e.lat, e.lon, 0.0, e.getTag("name", "") ?: ""); nPoi++
            }
            if (e.hasTags()) {
                for (f in amenityFlags { k -> e.getTag(k, null as String?) }) amenities += LatLon(e.lat, e.lon) to f
                poiKind(e.getTag("highway", null as String?), e.getTag("amenity", null as String?))?.let { kind ->
                    if (kind == "services" || kind == "rest_area")
                        areas += Area(kind, poiName({ k, d -> e.getTag(k, d) }, kind), ownFlags { k -> e.getTag(k, null as String?) }, null, LatLon(e.lat, e.lon))
                    else if (kind == "fuel" || kind == "charging") stations += Station(kind, poiValue({ k, d -> e.getTag(k, d) }, kind), LatLon(e.lat, e.lon))
                    else { sink.add(kind, e.lat, e.lon, 0.0, poiName({ k, d -> e.getTag(k, d) }, kind)); nPoi++ }
                }
            }
        }
        var nLanes = 0; var nDest = 0
        for (r in recs) {
            if (!coords.containsKey(r.a) || !coords.containsKey(r.b)) continue
            if (r.kind.startsWith("amenity:")) { amenities += unpack(coords.get(r.a)) to r.kind.last(); continue }
            val pa = unpack(coords.get(r.a)); val pb = unpack(coords.get(r.b))
            // lanes : point = fin (pb), cap = pa -> pb ; dest : point = départ (pa), cap = pa -> pb
            val at = if (r.kind == "lanes") pb else pa
            if (r.kind == "fuel" || r.kind == "charging") { stations += Station(r.kind, r.value, pa); continue }
            sink.add(r.kind, at.lat, at.lon, Geo.bearing(pa, pb), r.value)
            when (r.kind) { "lanes" -> nLanes++; "dest" -> nDest++; else -> nPoi++ }
        }
        // Aires : centre du tracé, puis équipements situés dans l'aire (services 350 m, aire de repos 200 m)
        for (a in areas) {
            if (a.at == null && a.ids != null) {
                var la = 0.0; var lo = 0.0; var n = 0
                for (id in a.ids) if (coords.containsKey(id)) { val p = unpack(coords.get(id)); la += p.lat; lo += p.lon; n++ }
                if (n > 0) a.at = LatLon(la / n, lo / n)
            }
            val c = a.at ?: continue
            val radius = if (a.kind == "services") 350.0 else 200.0
            val flags = HashSet(a.flags.toList())
            for ((p, f) in amenities) if (kotlin.math.abs(p.lat - c.lat) < 0.005 && Geo.distance(p, c) <= radius) flags += f
            val ordered = "FGERTP".filter { it in flags }
            sink.add(a.kind, c.lat, c.lon, 0.0, a.name + "|" + ordered); nPoi++
        }
        nPoi += mergeStations(stations, sink)
        var tollMeters = 0.0
        for (ids in tolls) {
            var prev: LatLon? = null
            var along = 0.0
            var next = 0.0
            var lastBr = 0.0
            for (id in ids) {
                if (!coords.containsKey(id)) { prev = null; continue }
                val p = unpack(coords.get(id))
                val pr = prev
                prev = p
                if (pr == null) continue
                val seg = Geo.distance(pr, p)
                if (seg <= 0.0) continue
                val br = Geo.bearing(pr, p)
                lastBr = br
                // Un point tous les 120 m : aucun endroit de la route n'est à plus de 60 m d'un point
                while (next <= along + seg) {
                    val f = (next - along) / seg
                    sink.add("toll", pr.lat + (p.lat - pr.lat) * f, pr.lon + (p.lon - pr.lon) * f, br, "")
                    next += 120.0
                }
                along += seg
                tollMeters += seg
            }
            if (prev != null && along > 0 && next - 120.0 < along - 1.0) {
                val q = prev
                sink.add("toll", q.lat, q.lon, lastBr, "")
            }
        }
        stats = "$nLanes carrefours avec voies, $nDest panneaux de direction, $nPoi radars, stations et aires, " +
            "${(tollMeters / 1000).toInt()} km de péage"
        onProgress?.invoke(1f)
    }

    /** « A61 · Toulouse ; Carcassonne » à partir de destination:ref / destination (suffixe :forward…). */
    private fun dest(tag: (String) -> String?, suffix: String): String? {
        val ref = tag("destination:ref$suffix")?.replace(";", ", ")
        val d = (tag("destination$suffix") ?: tag("destination:street$suffix"))?.split(';')?.map { it.trim() }?.filter { it.isNotEmpty() }
            ?.distinct()?.take(3)?.joinToString(", ")
        return listOfNotNull(ref, d).joinToString(" · ").takeIf { it.isNotEmpty() }
    }

    /** Équipement isolé : F carburant (+ G GPL), E recharge électrique, R restauration, T toilettes, P pique-nique. */
    private fun amenityFlags(tag: (String) -> String?): List<Char> = when {
        tag("amenity") == "fuel" -> listOfNotNull('F', if (tag("fuel:lpg") in YES) 'G' else null)
        tag("amenity") == "charging_station" -> listOf('E')
        tag("amenity") in setOf("restaurant", "fast_food", "cafe") -> listOf('R')
        tag("amenity") == "toilets" -> listOf('T')
        tag("leisure") == "picnic_table" || tag("tourism") == "picnic_site" -> listOf('P')
        else -> emptyList()
    }

    /** Services déclarés sur l'aire elle-même (toilets=yes, fuel=yes…). */
    private fun ownFlags(tag: (String) -> String?): String = buildString {
        if (tag("fuel") == "yes" || tag("amenity") == "fuel") append('F')
        if (tag("restaurant") == "yes" || tag("food") == "yes") append('R')
        if (tag("toilets") == "yes" || tag("toilets:disposal") != null) append('T')
        if (tag("picnic_table") == "yes" || tag("picnic_site") == "yes") append('P')
    }

    private fun poiKind(highway: String?, amenity: String?): String? = when {
        highway == "speed_camera" -> "camera"
        highway == "services" -> "services"
        highway == "rest_area" -> "rest_area"
        amenity == "fuel" -> "fuel"
        amenity == "charging_station" -> "charging"
        else -> null
    }

    /**
     * Valeur enregistrée : « nom » pour un radar, « nom|services|détail » pour une station ou une borne.
     * Station : F (+ G si GPL, + E si recharge sur place). Borne : E, détail « 4 points · 22 kW · Type 2, CCS ».
     */
    private fun poiValue(tag: (String, String?) -> String?, kind: String): String {
        val name = poiName(tag, kind).replace('|', '/')
        fun t(k: String) = tag(k, null)?.trim()?.takeIf { it.isNotEmpty() }
        return when (kind) {
            "fuel" -> {
                val lpg = t("fuel:lpg") in YES
                val ev = socketKeys(::t).isNotEmpty()
                val flags = "F" + (if (lpg) "G" else "") + (if (ev) "E" else "")
                "$name|$flags|" + (if (ev) chargeDetail(::t) else "")
            }
            "charging" -> "$name|E|" + chargeDetail(::t)
            else -> name
        }
    }

    private fun socketKeys(t: (String) -> String?): List<String> =
        SOCKETS.keys.filter { k -> t("socket:$k")?.let { it != "no" && it != "0" } == true }

    /** « 4 points · 22 kW · Type 2, CCS » à partir de capacity, socket:*, socket:*:output, charging_station:output. */
    private fun chargeDetail(t: (String) -> String?): String {
        val parts = ArrayList<String>()
        t("capacity")?.toIntOrNull()?.takeIf { it > 0 }?.let { parts += if (it == 1) "1 point" else "$it points" }
        val keys = socketKeys(t)
        val outputs = (keys.map { t("socket:$it:output") } + t("charging_station:output") + t("maxpower")).mapNotNull { kw(it) }
        outputs.maxOrNull()?.let { parts += "%d kW".format(java.util.Locale.ROOT, it.toInt()) }
        val names = keys.map { SOCKETS.getValue(it) }.distinct()
        if (names.isNotEmpty()) parts += names.joinToString(", ")
        return parts.joinToString(" · ").replace('|', '/')
    }

    private class Station(val kind: String, var value: String, val at: LatLon)

    /** Une borne à moins de 150 m d'une station-service lui ajoute « E » ; les autres bornes restent seules. */
    private fun mergeStations(list: List<Station>, sink: JunctionSink): Int {
        val fuel = list.filter { it.kind == "fuel" }
        var n = 0
        for (c in list.filter { it.kind == "charging" }) {
            val host = fuel.filter { kotlin.math.abs(it.at.lat - c.at.lat) < 0.002 }
                .minByOrNull { Geo.distance(it.at, c.at) }?.takeIf { Geo.distance(it.at, c.at) <= 150.0 }
            if (host == null) { sink.add("charging", c.at.lat, c.at.lon, 0.0, c.value); n++; continue }
            val (name, flags, detail) = split3(host.value)
            val cDetail = split3(c.value).third
            host.value = "$name|${if ('E' in flags) flags else flags + "E"}|${detail.ifEmpty { cDetail }}"
        }
        for (f in fuel) { sink.add("fuel", f.at.lat, f.at.lon, 0.0, f.value); n++ }
        return n
    }

    /** Nom affiché : nom ou enseigne ; pour un radar, la vitesse contrôlée. */
    private fun poiName(tag: (String, String?) -> String?, kind: String): String {
        if (kind == "camera") return tag("maxspeed", null)?.filter { it.isDigit() }.orEmpty()
        val name = tag("name", null)?.trim()
        val brand = tag("brand", null)?.trim()
        return when {
            name.isNullOrEmpty() -> brand.orEmpty()
            brand.isNullOrEmpty() || name.contains(brand, ignoreCase = true) -> name
            else -> "$name ($brand)"
        }
    }

    private fun read(f: (Any) -> Unit) {
        OSMInputFile(pbf).setWorkerThreads(2).open().use { input -> while (true) f(input.next ?: break) }
    }

    companion object {
        private val YES = setOf("yes", "1", "true")
        /** Prises (clés socket:*) -> nom affiché. */
        private val SOCKETS = linkedMapOf(
            "type2" to "Type 2", "type2_cable" to "Type 2", "type2_combo" to "CCS", "chademo" to "CHAdeMO",
            "type1" to "Type 1", "type1_combo" to "CCS", "typee" to "Prise domestique", "type3c" to "Type 3",
            "tesla_supercharger" to "Tesla", "tesla_supercharger_ccs" to "CCS",
        )

        /** « nom|services|détail » -> (nom, services, détail). */
        fun split3(v: String): Triple<String, String, String> {
            val p = v.split('|', limit = 3)
            return Triple(p[0], p.getOrElse(1) { "" }, p.getOrElse(2) { "" })
        }

        /** « 22 kW », « 50kW », « 7.4 kVA », « 150000 W » -> kW. */
        fun kw(v: String?): Double? {
            if (v == null) return null
            val m = Regex("([0-9]+(?:[.,][0-9]+)?)\\s*(kW|kVA|W|MW)?", RegexOption.IGNORE_CASE).find(v) ?: return null
            val x = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
            return when (m.groupValues[2].lowercase()) { "w" -> x / 1000; "mw" -> x * 1000; else -> x }.takeIf { it in 1.0..1000.0 }
        }

        val DRIVABLE = setOf("motorway", "trunk", "primary", "secondary", "tertiary", "unclassified", "residential",
            "motorway_link", "trunk_link", "primary_link", "secondary_link", "tertiary_link", "living_street", "service", "road")
        private fun pack(lat: Double, lon: Double): Long =
            (Math.round(lat * 1e7).toInt().toLong() shl 32) or (Math.round(lon * 1e7).toInt().toLong() and 0xffffffffL)
        private fun unpack(v: Long) = LatLon((v shr 32).toInt() / 1e7, v.toInt() / 1e7)
    }
}

package fr.navgps.tools

import fr.navgps.app.regionbuild.HttpRangeSource
import fr.navgps.app.regionbuild.JunctionBuild
import fr.navgps.app.regionbuild.MapSources
import fr.navgps.app.regionbuild.PbfTools
import fr.navgps.app.regionbuild.PmtilesExtractor
import fr.navgps.app.regionbuild.SearchIndexBuild
import fr.navgps.app.regionbuild.SearchSink
import fr.navgps.app.regionbuild.TerrainBuild
import fr.navgps.app.search.TextNormalize
import okhttp3.OkHttpClient
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Prépare sur GitHub Actions les fichiers d'une région, identiques à ceux que le téléphone
 * construisait lui-même :
 *   search.db     index des adresses et des lieux (FTS4, même schéma, table meta version)
 *   junctions.db  voies, panneaux, radars, stations, aires, péages (user_version = JunctionDb.VERSION)
 *   map.pmtiles   fond de carte extrait de Protomaps v4
 *   terrain.pmtiles relief (ombrage)
 *   bbox.txt      emprise ouest,sud,est,nord
 *
 * Usage : regionpack --out DIR --work DIR --pbf region.osm.pbf --parts a.pbf,b.pbf [--ban f1,f2]
 *                    [--steps search,junctions,map,relief]
 */
fun main(args: Array<String>) {
    val opt = HashMap<String, String>()
    var i = 0
    while (i < args.size) {
        val k = args[i].removePrefix("--")
        opt[k] = args.getOrElse(i + 1) { "" }
        i += 2
    }
    fun need(k: String) = opt[k] ?: run { System.err.println("Option --$k manquante"); exitProcess(2) }
    val out = File(need("out")).apply { mkdirs() }
    val work = File(need("work")).apply { mkdirs() }
    val steps = (opt["steps"] ?: "search,junctions,map,relief").split(',').map { it.trim() }.toSet()
    val pbf = opt["pbf"]?.let(::File)
    val parts = opt["parts"]?.split(',')?.filter { it.isNotBlank() }?.map(::File) ?: listOfNotNull(pbf)
    val ban = opt["ban"]?.split(',')?.filter { it.isNotBlank() }?.map(::File)?.filter { it.exists() } ?: emptyList()

    // Emprise : en-têtes des extraits Geofabrik (ou bbox.txt fourni)
    val bboxFile = File(out, "bbox.txt")
    val bbox = opt["bbox"]?.split(',')?.map { it.toDouble() }?.toDoubleArray() ?: run {
        val boxes = parts.map { PbfTools.bbox(it) ?: error("Emprise absente de ${it.name}") }
        doubleArrayOf(boxes.minOf { it[0] }, boxes.minOf { it[1] }, boxes.maxOf { it[2] }, boxes.maxOf { it[3] })
    }
    bboxFile.writeText(bbox.joinToString(","))
    log("Emprise ${bbox.joinToString(",")}")

    val http = OkHttpClient.Builder().connectTimeout(30, TimeUnit.SECONDS).readTimeout(120, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true).build()

    if ("search" in steps) timed("Index de recherche") { buildSearch(need("pbf").let(::File), ban, File(out, "search.db")) }
    if ("junctions" in steps) timed("Carrefours") { buildJunctions(need("pbf").let(::File), File(out, "junctions.db")) }
    if ("map" in steps) timed("Fond de carte") {
        val ex = PmtilesExtractor(HttpRangeSource(http, MapSources.PROTOMAPS_V4), bbox, MapSources.MAX_ZOOM,
            File(out, "map.pmtiles"), File(work, "map-work"))
        var last = 0L
        ex.onProgress = { d, t -> val now = System.currentTimeMillis(); if (now - last > 30_000) { last = now; log("  carte ${d * 100 / t.coerceAtLeast(1)} %") } }
        retry(5) { ex.run() }
    }
    if ("relief" in steps) timed("Relief") {
        val tb = TerrainBuild(TerrainBuild.httpFetcher(http), bbox, File(out, "terrain.pmtiles"), File(work, "relief-work"))
        retry(5) { tb.run() }
    }
    log("Terminé")
}

private fun log(s: String) = println("[${java.time.LocalTime.now().withNano(0)}] $s")

private fun timed(label: String, f: () -> Unit) {
    val t = System.currentTimeMillis()
    log("$label…")
    f()
    log("$label : ${(System.currentTimeMillis() - t) / 1000} s")
}

private fun retry(n: Int, f: () -> Unit) {
    for (k in 1..n) {
        try { f(); return } catch (e: Exception) {
            if (k == n) throw e
            log("  erreur (${e.message}), nouvel essai dans ${30 * k} s")
            Thread.sleep(30_000L * k)
        }
    }
}

private fun open(file: File): Connection {
    file.delete(); File(file.path + "-journal").delete()
    val c = DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}")
    c.createStatement().use { st ->
        st.execute("PRAGMA journal_mode=OFF")
        st.execute("PRAGMA synchronous=OFF")
        st.execute("PRAGMA page_size=4096")
        // Table attendue par android.database.sqlite (évite toute écriture à l'ouverture sur le téléphone)
        st.execute("CREATE TABLE android_metadata(locale TEXT)")
        st.execute("INSERT INTO android_metadata VALUES('fr_FR')")
    }
    c.autoCommit = false
    return c
}

/** Même schéma que RegionBuilder.buildSearchDb sur le téléphone. */
private fun buildSearch(pbf: File, ban: List<File>, out: File) {
    val tmp = File(out.path + ".tmp")
    val c = open(tmp)
    c.createStatement().use { st ->
        st.execute("CREATE TABLE places(id INTEGER PRIMARY KEY, name TEXT NOT NULL, detail TEXT, kind TEXT NOT NULL, category TEXT, lat REAL NOT NULL, lon REAL NOT NULL)")
        st.execute("CREATE VIRTUAL TABLE places_fts USING fts4(search, tokenize=simple)")
    }
    val ins = c.prepareStatement("INSERT INTO places(id, name, detail, kind, category, lat, lon) VALUES (?,?,?,?,?,?,?)")
    val insFts = c.prepareStatement("INSERT INTO places_fts(docid, search) VALUES (?,?)")
    var n = 0L
    val sink = object : SearchSink {
        override fun add(name: String, detail: String, kind: String, category: String?, lat: Double, lon: Double, extra: String) {
            val id = ++n
            ins.setLong(1, id); ins.setString(2, name); ins.setString(3, detail); ins.setString(4, kind)
            if (category != null) ins.setString(5, category) else ins.setNull(5, java.sql.Types.VARCHAR)
            ins.setDouble(6, lat); ins.setDouble(7, lon)
            ins.addBatch()
            insFts.setLong(1, id); insFts.setString(2, TextNormalize.normalize("$name $detail $extra"))
            insFts.addBatch()
            if (n % 20_000 == 0L) { ins.executeBatch(); insFts.executeBatch() }
            if (n % 1_000_000 == 0L) log("  $n lieux")
        }
    }
    val b = SearchIndexBuild(pbf, ban, sink)
    b.onProgress = { phase, f -> log("  $phase ${(f * 100).toInt()} %") }
    b.run()
    ins.executeBatch(); insFts.executeBatch()
    ins.close(); insFts.close()
    c.commit()
    c.autoCommit = true
    c.createStatement().use { st ->
        st.execute("CREATE INDEX idx_cat ON places(category, lat, lon)")
        // Adresse la plus proche d'une station ou d'une aire (SearchRepository.nearestAddress)
        st.execute("CREATE INDEX idx_kind ON places(kind, lat, lon)")
        st.execute("CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT)")
        st.execute("INSERT INTO meta VALUES('version', '${SearchIndexBuild.VERSION}')")
        st.execute("INSERT INTO meta VALUES('built', 'github')")
        st.execute("INSERT INTO places_fts(places_fts) VALUES('optimize')")
    }
    c.createStatement().use { it.executeUpdate("VACUUM") }
    c.close()
    out.delete(); check(tmp.renameTo(out))
    log("  $n lieux, ${out.length() / 1_000_000} Mo")
}

/** Même schéma que JunctionDb.build sur le téléphone. */
private fun buildJunctions(pbf: File, out: File) {
    val tmp = File(out.path + ".tmp")
    val c = open(tmp)
    c.createStatement().use { it.execute("CREATE TABLE junctions(kind TEXT NOT NULL, lat REAL NOT NULL, lon REAL NOT NULL, bearing REAL NOT NULL, value TEXT NOT NULL)") }
    val ins = c.prepareStatement("INSERT INTO junctions VALUES (?,?,?,?,?)")
    var n = 0L
    val b = JunctionBuild(pbf) { kind, lat, lon, bearing, value ->
        ins.setString(1, kind); ins.setDouble(2, lat); ins.setDouble(3, lon); ins.setDouble(4, bearing); ins.setString(5, value)
        ins.addBatch()
        if (++n % 20_000 == 0L) ins.executeBatch()
    }
    b.run()
    ins.executeBatch()
    ins.close()
    c.commit()
    c.autoCommit = true
    c.createStatement().use { st ->
        st.execute("CREATE INDEX idx_j ON junctions(kind, lat, lon)")
        st.execute("PRAGMA user_version = $JUNCTIONS_VERSION")
    }
    c.createStatement().use { it.executeUpdate("VACUUM") }
    c.close()
    out.delete(); check(tmp.renameTo(out))
    log("  ${b.stats}")
}

/** = fr.navgps.app.routing.JunctionDb.VERSION (classe Android, non incluse ici). */
const val JUNCTIONS_VERSION = 5

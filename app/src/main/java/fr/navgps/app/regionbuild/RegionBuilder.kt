package fr.navgps.app.regionbuild

import android.app.ActivityManager
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.StatFs
import fr.navgps.app.data.RegionInfo
import fr.navgps.app.data.RegionRepository
import fr.navgps.app.search.SearchRepository
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.time.LocalDate

/**
 * Prépare une région entièrement sur le téléphone, à partir de données libres téléchargées :
 *  1. extraits OpenStreetMap (.osm.pbf, Geofabrik), fusionnés si la région en compte plusieurs ;
 *  2. fond de carte : tuiles de la zone extraites du fond mondial Protomaps ;
 *  3. adresses de la Base Adresse Nationale (France) ;
 *  4. réseau routier Valhalla (tuiles préparées chaque semaine sur GitHub) ; 5. index de recherche.
 * Chaque étape terminée est marquée sur disque : en cas de coupure, la reprise repart de l'étape en cours,
 * et les téléchargements reprennent là où ils s'étaient arrêtés.
 */
class RegionBuilder(
    private val context: Context,
    private val http: OkHttpClient,
    private val regions: RegionRepository,
) {
    fun interface Progress { fun update(phase: String, fraction: Float) }

    /** Garder les données OpenStreetMap de chaque région, pour les mises à jour rapides (modifications du jour seulement). */
    var keepOsm: () -> Boolean = { true }

    /** Réseau routier Valhalla (tuiles GitHub). */
    private val tiles get() = (context.applicationContext as fr.navgps.app.NavGpsApp).routingTiles
    /** Régions toutes prêtes (GitHub). */
    private val packs get() = (context.applicationContext as fr.navgps.app.NavGpsApp).regionPacks

    private val workRoot = File(context.getExternalFilesDir(null) ?: context.filesDir, "regions-work")

    fun workDir(id: String) = File(workRoot, id)
    fun hasPartialWork(id: String) = workDir(id).exists()
    fun discard(id: String) { workDir(id).deleteRecursively() }

    // ---------- Estimations affichées avant le téléchargement ----------
    data class Estimate(
        val downloadMb: Int, val installedMb: Int, val peakMb: Int, val freeMb: Long,
        val heapMb: Int, val memoryRisk: Boolean,
    )

    fun estimate(r: RegionInfo, pack: fr.navgps.app.data.RegionPackEntry? = null): Estimate {
        val dir0 = context.getExternalFilesDir(null) ?: context.filesDir
        if (pack != null) {
            val dl = (pack.files.values.sumOf { it.download } / 1_000_000).toInt()
            val inst = (pack.files.values.sumOf { it.bytes } / 1_000_000).toInt() + r.pbfMb / 2 // + réseau routier
            val freeMb = StatFs(dir0.path).availableBytes / 1_000_000
            return Estimate(dl + r.pbfMb / 3, inst, inst + dl / 2, freeMb, 0, false)
        }
        val pbf = r.pbfMb.coerceAtLeast(5)
        val ban = r.ban.size * 25
        val tiles = (pbf * 1.5).toInt()
        val graph = pbf
        val search = (pbf * 0.3).toInt() + r.ban.size * 60
        val installed = tiles + graph + search
        val peak = pbf * (if (r.sources.size > 1) 2 else 1) + ban + installed
        val dir = context.getExternalFilesDir(null) ?: context.filesDir
        val free = StatFs(dir.path).availableBytes / 1_000_000
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val heap = am.largeMemoryClass
        return Estimate(pbf + tiles + ban, installed, peak, free, heap, pbf > heap * 0.6)
    }

    // ---------- Construction ----------
    suspend fun build(r: RegionInfo, progress: Progress) {
        require(r.sources.isNotEmpty()) { "Région sans source de données" }
        // Région toute prête sur GitHub : simple téléchargement, rien à calculer sur le téléphone
        packs.entryFor(r.id)?.let { entry -> installFromPacks(r, entry, progress); return }
        val work = workDir(r.id).apply { mkdirs() }
        val pkg = File(work, "pkg").apply { mkdirs() }
        fun done(step: String) = File(work, "$step.done").exists()
        fun mark(step: String) = File(work, "$step.done").writeText(System.currentTimeMillis().toString())

        // Poids des étapes dans la barre de progression
        val W = linkedMapOf("osm" to 0.22f, "merge" to 0.05f, "map" to 0.25f, "relief" to 0.05f, "ban" to 0.05f, "graph" to 0.20f, "search" to 0.15f, "junctions" to 0.03f)
        var base = 0f
        fun sub(step: String, label: String): (Float) -> Unit {
            val start = base; val w = W[step]!!
            base += w
            return { f -> progress.update(label, start + w * f.coerceIn(0f, 1f)) }
        }

        // 1. OpenStreetMap
        val pOsm = sub("osm", "Téléchargement des données OpenStreetMap")
        val parts = r.sources.map { src -> File(work, "part-" + src.substringAfterLast('/') + ".osm.pbf") }
        val merged = File(work, "region.osm.pbf")
        if (!done("osm")) {
            // État des mises à jour relevé AVANT le téléchargement : au pire, une journée de modifications sera réappliquée
            fetchStates(r, File(work, "state.txt"))
            for ((i, src) in r.sources.withIndex()) {
                currentCoroutineContext().ensureActive()
                download("https://download.geofabrik.de/$src-latest.osm.pbf", parts[i]) { f -> pOsm((i + f) / r.sources.size) }
            }
            mark("osm")
        }
        pOsm(1f)

        // 2. Emprise + fusion
        val pMerge = sub("merge", "Préparation des données")
        val bboxFile = File(work, "bbox.txt")
        if (!done("merge")) {
            if (!bboxFile.exists()) {
                val boxes = parts.map { PbfTools.bbox(it) ?: error("Emprise absente de ${it.name}") }
                val bbox = doubleArrayOf(boxes.minOf { it[0] }, boxes.minOf { it[1] }, boxes.maxOf { it[2] }, boxes.maxOf { it[3] })
                bboxFile.writeText(bbox.joinToString(","))
            }
            if (parts.all { it.exists() }) {
                runInterruptible { if (parts.size == 1) { merged.delete(); check(parts[0].renameTo(merged)) } else PbfTools.merge(parts, merged) { pMerge(it) } }
            }
            check(merged.exists()) { "Données OpenStreetMap manquantes" }
            mark("merge")
            parts.forEach { it.delete() }
        }
        val bbox = bboxFile.readText().split(',').map { it.toDouble() }.toDoubleArray()
        pMerge(1f)

        // 3. Fond de carte
        val pMap = sub("map", "Téléchargement de la carte")
        if (!done("map")) {
            val ex = PmtilesExtractor(HttpRangeSource(http, MapSources.PROTOMAPS_V4), bbox, MapSources.MAX_ZOOM, File(pkg, "map.pmtiles"), File(work, "map-work"))
            ex.onProgress = { d, t -> pMap(if (t > 0) d.toFloat() / t else 0f) }
            pMap(0f)
            runInterruptible { ex.run() }
            mark("map")
        }
        pMap(1f)

        // 3 bis. Relief (ombrage des pentes) : facultatif, la région reste utilisable sans
        val pRelief = sub("relief", "Téléchargement du relief")
        if (!done("relief")) {
            runCatching {
                val tb = TerrainBuild(TerrainBuild.httpFetcher(http), bbox, File(pkg, "terrain.pmtiles"), File(work, "relief-work"))
                tb.onProgress = { d, t -> pRelief(d.toFloat() / t) }
                runInterruptible { tb.run() }
            }.onFailure { if (it is InterruptedException || it is kotlinx.coroutines.CancellationException) throw it }
            mark("relief")
        }
        pRelief(1f)

        // 4. Adresses (France)
        val pBan = sub("ban", "Téléchargement des adresses")
        val banFiles = r.ban.map { File(work, "adresses-$it.csv.gz") }
        if (!done("ban")) {
            for ((i, d) in r.ban.withIndex()) {
                currentCoroutineContext().ensureActive()
                download("https://adresse.data.gouv.fr/data/ban/adresses/latest/csv/adresses-$d.csv.gz", banFiles[i]) { f -> pBan((i + f) / r.ban.size) }
            }
            mark("ban")
        }
        pBan(1f)

        // 5. Réseau routier Valhalla : tuiles préparées sur GitHub (facultatif ici : la région reste utilisable,
        //    et le réseau peut être téléchargé plus tard depuis « Cartes hors ligne »)
        val pGraph = sub("graph", "Téléchargement du réseau routier")
        if (!done("graph")) {
            pGraph(0f)
            runCatching { tiles.installRegion(r.id) { _, f -> pGraph(f) } }
                .onFailure { e ->
                    if (e is kotlinx.coroutines.CancellationException || e is InterruptedException) throw e
                    File(work, "routing-error.txt").writeText(e.message ?: "erreur")
                }
            mark("graph")
        }
        pGraph(1f)

        // 6. Index de recherche
        val pSearch = sub("search", "Index des adresses et des lieux")
        val db = File(pkg, "search.db")
        if (!done("search")) {
            val tmp = File(pkg, "search.db.tmp"); tmp.delete(); File(tmp.path + "-journal").delete()
            runInterruptible { buildSearchDb(merged, banFiles.filter { it.exists() }, tmp) { _, f -> pSearch(f) } }
            db.delete(); check(tmp.renameTo(db))
            mark("search")
        }
        pSearch(1f)

        // 7. Voies et directions des panneaux
        val pJ = sub("junctions", "Voies et panneaux de direction")
        if (!done("junctions")) {
            runInterruptible { fr.navgps.app.routing.JunctionDb.build(merged, File(pkg, "junctions.db.tmp")) { pJ(it) } }
            File(pkg, "junctions.db").delete(); check(File(pkg, "junctions.db.tmp").renameTo(File(pkg, "junctions.db")))
            mark("junctions")
        }
        pJ(1f)

        // 8. Installation
        progress.update("Installation", 0.99f)
        val states = OsmUpdates.readLocal(File(work, "state.txt"))
        keepOsmData(merged, states, pkg)
        val info = r.copy(
            bbox = bbox.toList(), date = dataDate(states), tileSchema = "protomaps", url = "",
        )
        regions.installDir(pkg, info)
        work.deleteRecursively()
    }

    /** Installation d'une région toute prête : fond de carte, lieux, carrefours, relief, puis réseau routier. */
    private suspend fun installFromPacks(r: RegionInfo, entry: fr.navgps.app.data.RegionPackEntry, progress: Progress) {
        val work = workDir(r.id).apply { mkdirs() }
        val pkg = File(work, "pkg").apply { mkdirs() }
        val names = fr.navgps.app.data.RegionPacks.ALL.filter { it in entry.files }
        val sizes = names.associateWith { entry.files.getValue(it).download.coerceAtLeast(1).toFloat() }
        val graphWeight = 0.15f * sizes.values.sum()
        val total = sizes.values.sum() + graphWeight
        var base = 0f
        val labels = mapOf("map.pmtiles" to "Téléchargement de la carte", "search.db" to "Téléchargement des adresses et des lieux",
            "junctions.db" to "Téléchargement des panneaux, stations et péages", "terrain.pmtiles" to "Téléchargement du relief")
        for (n in names) {
            val w = sizes.getValue(n) / total
            val start = base
            if (!File(work, "$n.done").exists()) {
                packs.fetch(entry, n, pkg, File(work, "dl")) { f -> progress.update(labels[n] ?: n, start + w * f) }
                File(work, "$n.done").writeText("1")
            }
            base += w
        }
        val pGraph = base
        if (!File(work, "graph.done").exists()) {
            runCatching { tiles.installRegion(r.id) { _, f -> progress.update("Téléchargement du réseau routier", pGraph + graphWeight / total * f) } }
                .onFailure { e ->
                    if (e is kotlinx.coroutines.CancellationException || e is InterruptedException) throw e
                    File(work, "routing-error.txt").writeText(e.message ?: "erreur")
                }
            File(work, "graph.done").writeText("1")
        }
        progress.update("Installation", 0.99f)
        packs.writeHashes(pkg, names.associateWith { entry.files.getValue(it).sha256 })
        File(work, "dl").deleteRecursively()
        regions.installDir(pkg, r.copy(bbox = entry.bbox, date = entry.osmDate, tileSchema = "protomaps", url = ""))
        work.deleteRecursively()
    }

    /**
     * Mise à jour d'une région toute prête : seuls les fichiers republiés depuis l'installation sont téléchargés
     * (le fond de carte seulement si [UpdateOptions.map] ou s'il a changé de version et qu'on le demande).
     */
    private suspend fun updateFromPacks(r: RegionInfo, inst: fr.navgps.app.data.InstalledRegion, entry: fr.navgps.app.data.RegionPackEntry,
                                        opt: UpdateOptions, progress: Progress): UpdateResult {
        val wanted = buildList {
            add("search.db"); add("junctions.db")
            if (opt.map || !inst.dir.resolve("map.pmtiles").exists()) add("map.pmtiles")
            if (opt.map || !inst.terrain.exists()) add("terrain.pmtiles")
        }
        val todo = packs.changed(entry, inst.dir, wanted)
        if (todo.isEmpty() && !opt.roads) return UpdateResult(true, null, -1, inst.info.date)
        val work = File(workDir(r.id).path + "-maj").apply { mkdirs() }
        val pkg = File(work, "pkg").apply { mkdirs() }
        val sizes = todo.associateWith { entry.files.getValue(it).download.coerceAtLeast(1).toFloat() }
        val total = sizes.values.sum().coerceAtLeast(1f) * (if (opt.roads) 1.3f else 1f)
        var base = 0f
        for (n in todo) {
            val w = sizes.getValue(n) / total
            val start = base
            if (!File(work, "$n.done").exists()) {
                packs.fetch(entry, n, pkg, File(work, "dl")) { f -> progress.update("Mise à jour : $n", start + w * f) }
                File(work, "$n.done").writeText("1")
            }
            base += w
        }
        if (opt.roads && !File(work, "graph.done").exists()) {
            val start = base
            if (tiles.hasRouting(r.id)) tiles.updateAll { _, f -> progress.update("Mise à jour du réseau routier", start + (1 - start) * f) }
            else tiles.installRegion(r.id) { _, f -> progress.update("Téléchargement du réseau routier", start + (1 - start) * f) }
            File(work, "graph.done").writeText("1")
        }
        progress.update("Installation", 0.99f)
        val hashes = packs.installedHashes(inst.dir) + todo.associateWith { entry.files.getValue(it).sha256 }
        packs.writeHashes(pkg, hashes)
        File(work, "dl").deleteRecursively()
        // Les données OpenStreetMap gardées pour les « mises à jour rapides » ne servent plus
        File(inst.dir, "osm").deleteRecursively()
        regions.replaceFiles(r.id, pkg, inst.info.copy(date = entry.osmDate, bbox = entry.bbox.ifEmpty { inst.info.bbox }))
        work.deleteRecursively()
        return UpdateResult(false, null, -1, entry.osmDate)
    }

    /** Date des données : celle de l'état Geofabrik (la plus ancienne des extraits), sinon aujourd'hui. */
    private fun dataDate(states: Map<String, OsmUpdates.State>): String =
        states.values.map { it.date }.filter { it.length == 10 }.minOrNull() ?: LocalDate.now().toString()

    private fun fetchStates(r: RegionInfo, out: File): Map<String, OsmUpdates.State> {
        val states = runCatching { r.sources.associateWith { OsmUpdates.fetchState(http, it) } }.getOrNull() ?: return emptyMap()
        OsmUpdates.writeLocal(out, states)
        return states
    }

    /** Range les données OpenStreetMap dans le paquet (osm/), pour les prochaines mises à jour. */
    private fun keepOsmData(merged: File, states: Map<String, OsmUpdates.State>, pkg: File) {
        val dir = File(pkg, "osm")
        if (!keepOsm() || states.isEmpty() || !merged.exists()) { dir.deleteRecursively(); return }
        dir.mkdirs()
        val target = File(dir, "region.osm.pbf")
        target.delete()
        if (!merged.renameTo(target)) merged.copyTo(target, overwrite = true)
        OsmUpdates.writeLocal(File(dir, "state.txt"), states)
    }

    /** Ce qu'une mise à jour refait. */
    data class UpdateOptions(
        /** Réseau routier (graphe) recalculé : nouvelles routes, sens uniques… (long). */
        val roads: Boolean = false,
        /** Fond de carte retéléchargé (affichage des nouvelles routes, bâtiments…). */
        val map: Boolean = false,
    )

    /** Résultat d'une mise à jour, pour la notification. */
    data class UpdateResult(val upToDate: Boolean, val viaDiffs: Int?, val roadChanges: Int, val date: String)

    /**
     * Met à jour une région installée avec les données OpenStreetMap du jour.
     * Si l'extrait de la région a été gardé, seules les modifications quotidiennes sont téléchargées et appliquées ;
     * sinon (première fois, ou plus de 4 mois d'écart) l'extrait complet est retéléchargé.
     * Toujours refaits : lieux et adresses, voies et panneaux, radars, stations, aires, péages.
     * Selon les options : réseau routier, fond de carte. Les adresses BAN sont reprises de l'ancien index.
     */
    suspend fun update(r: RegionInfo, opt: UpdateOptions, progress: Progress): UpdateResult {
        require(r.sources.isNotEmpty()) { "Région sans source de données" }
        val inst = regions.installed.value.firstOrNull { it.info.id == r.id } ?: error("Région non installée")
        packs.entryFor(r.id)?.let { entry -> return updateFromPacks(r, inst, entry, opt, progress) }
        val work = File(workDir(r.id).path + "-maj").apply { mkdirs() }
        val pkg = File(work, "pkg").apply { mkdirs() }
        fun done(step: String) = File(work, "$step.done").exists()
        fun mark(step: String) = File(work, "$step.done").writeText(System.currentTimeMillis().toString())
        val keptPbf = File(inst.dir, "osm/region.osm.pbf")
        val keptState = File(inst.dir, "osm/state.txt")
        val merged = File(work, "region.osm.pbf")
        val stateFile = File(work, "state.txt")
        val W = linkedMapOf("osm" to 0.30f, "graph" to (if (opt.roads) 0.35f else 0f), "junctions" to 0.08f, "search" to 0.17f,
            "map" to (if (opt.map) 0.25f else 0f), "relief" to 0.02f)
        val sum = W.values.sum()
        var base = 0f
        fun sub(step: String, label: String): (Float) -> Unit {
            val start = base; val w = W[step]!! / sum
            base += w
            return { f -> progress.update(label, start + w * f.coerceIn(0f, 1f)) }
        }

        // 1. Données OpenStreetMap à jour
        val pOsm = sub("osm", "Modifications OpenStreetMap")
        var viaDiffs: Int? = null
        var roadChanges = -1
        if (!done("osm")) {
            pOsm(0f)
            val remote = r.sources.associateWith { OsmUpdates.fetchState(http, it) }
            val local = if (keptPbf.exists()) OsmUpdates.readLocal(keptState) else emptyMap()
            val pending = OsmUpdates.pendingDiffs(local, remote)
            val jVersion = fr.navgps.app.routing.JunctionDb.versionOf(inst.junctionsDb)
            val sVersion = SearchRepository.versionOf(inst.searchDb)
            if (pending == 0 && !opt.map && !opt.roads && jVersion >= fr.navgps.app.routing.JunctionDb.VERSION &&
                sVersion >= SearchIndexBuild.VERSION && inst.terrain.exists()) {
                work.deleteRecursively()
                return UpdateResult(true, 0, 0, inst.info.date)
            }
            if (pending != null) {
                // Modifications jour par jour, appliquées par lots (mémoire limitée)
                val diffDir = File(work, "diffs").apply { mkdirs() }
                val files = ArrayList<File>()
                var i = 0
                for (src in r.sources) for (seq in local.getValue(src).sequence + 1..remote.getValue(src).sequence) {
                    currentCoroutineContext().ensureActive()
                    val f = File(diffDir, src.substringAfterLast('/') + "-$seq.osc.gz")
                    download(OsmUpdates.diffUrl(src, seq), f) {}
                    files += f
                    pOsm(0.5f * ++i / pending.coerceAtLeast(1))
                }
                var cur = keptPbf
                var changes = OsmChangeSet()
                var batch = 0
                roadChanges = 0
                suspend fun flush() {
                    if (changes.isEmpty()) return
                    val next = File(work, "maj-${batch++}.osm.pbf")
                    roadChanges += changes.roadChanges()
                    val c = changes
                    runInterruptible { PbfTools.applyChanges(cur, c, next) }
                    if (cur != keptPbf) cur.delete()
                    cur = next
                    changes = OsmChangeSet()
                }
                files.forEachIndexed { k, f ->
                    currentCoroutineContext().ensureActive()
                    runInterruptible { java.util.zip.GZIPInputStream(f.inputStream().buffered(1 shl 16)).use { changes.read(it) } }
                    if (changes.size > 1_200_000) flush()
                    pOsm(0.5f + 0.45f * (k + 1) / files.size)
                }
                flush()
                if (cur == keptPbf) keptPbf.copyTo(merged, overwrite = true) else { merged.delete(); check(cur.renameTo(merged)) }
                viaDiffs = pending
            } else {
                // Extrait complet (première mise à jour, ou données trop anciennes)
                val parts = r.sources.map { src -> File(work, "part-" + src.substringAfterLast('/') + ".osm.pbf") }
                for ((k, src) in r.sources.withIndex()) {
                    currentCoroutineContext().ensureActive()
                    download("https://download.geofabrik.de/$src-latest.osm.pbf", parts[k]) { f -> pOsm(0.9f * (k + f) / r.sources.size) }
                }
                runInterruptible { if (parts.size == 1) { merged.delete(); check(parts[0].renameTo(merged)) } else PbfTools.merge(parts, merged) {} }
                parts.forEach { it.delete() }
            }
            OsmUpdates.writeLocal(stateFile, remote)
            File(work, "diffs").deleteRecursively()
            File(work, "result.txt").writeText("${viaDiffs ?: -1}|$roadChanges")
            mark("osm")
        } else File(work, "result.txt").takeIf { it.exists() }?.readText()?.split('|')?.let {
            viaDiffs = it[0].toIntOrNull()?.takeIf { v -> v >= 0 }; roadChanges = it.getOrNull(1)?.toIntOrNull() ?: -1
        }
        pOsm(1f)
        val states = OsmUpdates.readLocal(stateFile)

        // 2. Réseau routier : la région est fermée pendant le calcul (mémoire), rouverte ensuite quoi qu'il arrive
        var closed = false
        try {
            if (opt.roads) {
                // Réseau routier : dernière version publiée sur GitHub (tout le jeu de tuiles, jamais de mélange de versions)
                val pGraph = sub("graph", "Mise à jour du réseau routier")
                if (!done("graph")) {
                    if (tiles.hasRouting(r.id)) tiles.updateAll { _, f -> pGraph(f) } else tiles.installRegion(r.id) { _, f -> pGraph(f) }
                    mark("graph")
                }
                pGraph(1f)
            }

            // 3. Voies, panneaux, radars, stations, aires, péages
            val pJ = sub("junctions", "Voies, panneaux, stations et péages")
            if (!done("junctions")) {
                val tmp = File(pkg, "junctions.db.tmp")
                runInterruptible { fr.navgps.app.routing.JunctionDb.build(merged, tmp) { pJ(it) } }
                File(pkg, "junctions.db").delete(); check(tmp.renameTo(File(pkg, "junctions.db")))
                mark("junctions")
            }
            pJ(1f)

            // 4. Lieux et adresses (adresses BAN reprises de l'index actuel)
            val pSearch = sub("search", "Index des adresses et des lieux")
            if (!done("search")) {
                val tmp = File(pkg, "search.db.tmp"); tmp.delete(); File(tmp.path + "-journal").delete()
                val reuseBan = r.ban.isNotEmpty() && countAddresses(inst.searchDb) > 0
                val banFiles = if (reuseBan || r.ban.isEmpty()) emptyList() else r.ban.map { File(work, "adresses-$it.csv.gz") }.also { files ->
                    for ((k, d) in r.ban.withIndex()) download("https://adresse.data.gouv.fr/data/ban/adresses/latest/csv/adresses-$d.csv.gz", files[k]) {}
                }
                runInterruptible {
                    buildSearchDb(merged, banFiles, tmp, if (reuseBan) inst.searchDb else null) { _, f -> pSearch(f) }
                }
                File(pkg, "search.db").delete(); check(tmp.renameTo(File(pkg, "search.db")))
                banFiles.forEach { it.delete() }
                mark("search")
            }
            pSearch(1f)

            // 5. Fond de carte (facultatif)
            val bbox = inst.info.bbox.takeIf { it.size == 4 }?.toDoubleArray()
            if (opt.map && bbox != null) {
                val pMap = sub("map", "Téléchargement de la carte")
                if (!done("map")) {
                    val ex = PmtilesExtractor(HttpRangeSource(http, MapSources.PROTOMAPS_V4), bbox, MapSources.MAX_ZOOM, File(pkg, "map.pmtiles"), File(work, "map-work"))
                    ex.onProgress = { d, t -> pMap(if (t > 0) d.toFloat() / t else 0f) }
                    runInterruptible { ex.run() }
                    File(work, "map-work").deleteRecursively()
                    mark("map")
                }
                pMap(1f)
            }

            // 6. Relief, s'il manque
            if (!inst.terrain.exists() && bbox != null && !done("relief")) {
                val pRelief = sub("relief", "Téléchargement du relief")
                runCatching {
                    val tb = TerrainBuild(TerrainBuild.httpFetcher(http), bbox, File(pkg, "terrain.pmtiles"), File(work, "relief-work"))
                    tb.onProgress = { d, t -> pRelief(d.toFloat() / t) }
                    runInterruptible { tb.run() }
                }.onFailure { if (it is InterruptedException || it is kotlinx.coroutines.CancellationException) throw it }
                mark("relief")
            }

            // 7. Mise en place : les fichiers refaits remplacent les anciens, le reste (carte, graphe…) est gardé
            progress.update("Installation", 0.99f)
            keepOsmData(merged, states, pkg)
            if (!keepOsm()) File(inst.dir, "osm").deleteRecursively()
            File(pkg, "map-work").deleteRecursively()
            val date = dataDate(states)
            regions.replaceFiles(r.id, pkg, inst.info.copy(date = date))
            closed = false
            work.deleteRecursively()
            return UpdateResult(false, viaDiffs, roadChanges, date)
        } finally {
            if (closed) regions.onInstalled?.invoke(r.id)
        }
    }

    private fun countAddresses(db: File): Long = if (!db.exists()) 0 else runCatching {
        SQLiteDatabase.openDatabase(db.path, null, SQLiteDatabase.OPEN_READONLY).use { d ->
            d.rawQuery("SELECT count(*) FROM places WHERE kind='address'", null).use { c -> if (c.moveToFirst()) c.getLong(0) else 0 }
        }
    }.getOrDefault(0)

    /**
     * Complète une région déjà installée (voies, panneaux, radars, stations, GPL et recharge, lieux, relief) :
     * c'est une mise à jour légère, avec les données OpenStreetMap du jour.
     */
    suspend fun buildJunctionsOnly(r: RegionInfo, progress: Progress) { update(r, UpdateOptions(), progress) }

    /** Téléchargement avec reprise (en-tête Range) et nouvelles tentatives. */
    private suspend fun download(url: String, out: File, onProgress: (Float) -> Unit) {
        if (out.exists()) return
        val part = File(out.path + ".part")
        var attempt = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            try {
                runInterruptible { downloadOnce(url, part, onProgress) }
                check(part.renameTo(out))
                return
            } catch (e: IOException) {
                if (++attempt >= 8) throw IOException("Téléchargement impossible (${url.substringAfter("//").substringBefore('/')}) : ${e.message}", e)
                kotlinx.coroutines.delay(minOf(60_000L, 3_000L shl attempt))
            }
        }
    }

    private fun downloadOnce(url: String, part: File, onProgress: (Float) -> Unit) {
        val already = if (part.exists()) part.length() else 0L
        val req = Request.Builder().url(url).apply { if (already > 0) header("Range", "bytes=$already-") }.build()
        http.newCall(req).execute().use { rsp ->
            if (rsp.code == 416) return // déjà complet
            if (!rsp.isSuccessful) throw IOException("HTTP ${rsp.code}")
            val append = rsp.code == 206
            val body = rsp.body ?: throw IOException("réponse vide")
            val total = (if (append) already else 0L) + body.contentLength().coerceAtLeast(0)
            var doneBytes = if (append) already else 0L
            FileOutputStream(part, append).use { o ->
                body.byteStream().use { input ->
                    val buf = ByteArray(1 shl 16); var last = 0L
                    while (true) {
                        if (Thread.interrupted()) throw InterruptedException()
                        val n = input.read(buf); if (n < 0) break
                        o.write(buf, 0, n); doneBytes += n
                        if (doneBytes - last > 1_000_000 && total > 0) { last = doneBytes; onProgress(doneBytes.toFloat() / total) }
                    }
                }
            }
            if (total > 0 && doneBytes < total) throw IOException("connexion interrompue")
        }
    }

    /** Adresses de l'ancien index : « 12bis Rue X » / « 81000 Albi » -> numéro, voie, code postal, commune. */
    private fun oldAddresses(db: SQLiteDatabase, f: (String, String, String, String, Double, Double) -> Unit) {
        db.rawQuery("SELECT name, detail, lat, lon FROM places WHERE kind='address'", null).use { c ->
            while (c.moveToNext()) {
                val name = c.getString(0) ?: continue
                val sp = name.indexOf(' ')
                if (sp <= 0) continue
                val detail = c.getString(1) ?: ""
                val hasCp = detail.length >= 5 && detail.take(5).all { it.isDigit() }
                f(name.substring(0, sp), name.substring(sp + 1), if (hasCp) detail.take(5) else "",
                    if (hasCp) detail.drop(5).trim() else detail, c.getDouble(2), c.getDouble(3))
            }
        }
    }

    private fun buildSearchDb(pbf: File, ban: List<File>, out: File, oldDb: File? = null, progress: (String, Float) -> Unit) {
        val db = SQLiteDatabase.openOrCreateDatabase(out, null)
        try {
            // Les PRAGMA renvoient une ligne : rawQuery obligatoire sur Android (execSQL les refuse)
            db.rawQuery("PRAGMA journal_mode=OFF", null).use { it.moveToFirst() }
            db.rawQuery("PRAGMA synchronous=OFF", null).use { it.moveToFirst() }
            db.execSQL("CREATE TABLE places(id INTEGER PRIMARY KEY, name TEXT NOT NULL, detail TEXT, kind TEXT NOT NULL, category TEXT, lat REAL NOT NULL, lon REAL NOT NULL)")
            db.execSQL("CREATE VIRTUAL TABLE places_fts USING fts4(search, tokenize=simple)")
            val ins = db.compileStatement("INSERT INTO places(name, detail, kind, category, lat, lon) VALUES (?,?,?,?,?,?)")
            val insFts = db.compileStatement("INSERT INTO places_fts(docid, search) VALUES (?,?)")
            var n = 0
            db.beginTransaction()
            val sink = object : SearchSink {
                override fun add(name: String, detail: String, kind: String, category: String?, lat: Double, lon: Double, extra: String) {
                    ins.clearBindings()
                    ins.bindString(1, name); ins.bindString(2, detail); ins.bindString(3, kind)
                    if (category != null) ins.bindString(4, category) else ins.bindNull(4)
                    ins.bindDouble(5, lat); ins.bindDouble(6, lon)
                    val id = ins.executeInsert()
                    insFts.bindLong(1, id); insFts.bindString(2, SearchRepository.normalize("$name $detail $extra"))
                    insFts.executeInsert()
                    if (++n % 50_000 == 0) { db.setTransactionSuccessful(); db.endTransaction(); db.beginTransaction() }
                }
            }
            val old = oldDb?.let { SQLiteDatabase.openDatabase(it.path, null, SQLiteDatabase.OPEN_READONLY) }
            val b = try {
                SearchIndexBuild(pbf, ban, sink,
                    banRecords = old?.let { o -> { f -> oldAddresses(o, f) } },
                    oldStreets = old?.let { o -> { f ->
                        o.rawQuery("SELECT name, detail, lat, lon FROM places WHERE kind='street'", null).use { c ->
                            while (c.moveToNext()) f(c.getString(0), c.getString(1) ?: "", c.getDouble(2), c.getDouble(3))
                        }
                    } },
                ).also { it.onProgress = progress; it.run() }
            } finally { old?.close() }
            db.setTransactionSuccessful(); db.endTransaction()
            db.execSQL("CREATE INDEX idx_cat ON places(category, lat, lon)")
            db.execSQL("CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT)")
            db.execSQL("INSERT INTO meta VALUES('version', '${SearchIndexBuild.VERSION}')")
            db.execSQL("INSERT INTO places_fts(places_fts) VALUES('optimize')")
        } finally {
            if (db.inTransaction()) db.endTransaction()
            db.close()
        }
    }

    /** Fait avancer doucement la barre pendant une étape sans mesure de progression (calcul du graphe). */
    private class Ticker(private val f: (Float) -> Unit) {
        @Volatile private var running = true
        private var thread: Thread? = null
        fun start(estimateSeconds: Int) {
            thread = Thread {
                val t0 = System.currentTimeMillis()
                while (running) {
                    val s = (System.currentTimeMillis() - t0) / 1000.0
                    f((0.05 + 0.9 * (1 - Math.exp(-s / estimateSeconds))).toFloat())
                    try { Thread.sleep(2_000) } catch (_: InterruptedException) { break }
                }
            }.apply { isDaemon = true; start() }
        }
        fun stop() { running = false; thread?.interrupt() }
    }
}

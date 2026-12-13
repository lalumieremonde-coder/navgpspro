package fr.navgps.app.data

import android.content.Context
import fr.navgps.app.core.LatLon
import fr.navgps.app.routing.Crossing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

/** Manifeste publié chaque semaine sur GitHub (Releases) avec les tuiles Valhalla. */
@Serializable
data class TilesManifest(
    val format: Int = 1,
    /** Étiquette de la publication GitHub : les fichiers sont dans …/releases/download/<tag>/ */
    val tag: String = "",
    val built: String = "",
    val valhalla: String = "",
    val datasets: Map<String, TilesDataset> = emptyMap(),
    val packs: Map<String, TilesPack> = emptyMap(),
    val crossings: List<TilesCrossing> = emptyList(),
)

@Serializable
data class TilesDataset(val version: String = "", val osmDate: String = "", val name: String = "")

@Serializable
data class TilesPack(val dataset: String = "", val file: String = "", val bytes: Long = 0, val sha256: String = "",
                     val tiles: Int = 0, val unpacked: Long = 0)

@Serializable
data class TilesCrossing(val a: String, val b: String, val lat: Double, val lon: Double, val cls: String = "")

/** État local : version installée de chaque jeu de tuiles, paquet installé de chaque région. */
@Serializable
data class TilesState(
    val datasets: Map<String, TilesDataset> = emptyMap(),
    /** région -> jeu de tuiles */
    val packs: Map<String, String> = emptyMap(),
    val crossings: List<TilesCrossing> = emptyList(),
    /** Dernière vérification (ms) et dernière version publiée vue. */
    val checkedAt: Long = 0,
    val latestTag: String = "",
)

/**
 * Réseau routier Valhalla : tuiles préparées chaque semaine sur GitHub, téléchargées par région.
 *
 * Toutes les régions d'un même jeu de tuiles partagent un seul dossier (les tuiles en bordure sont communes),
 * ce qui fait un seul réseau routier : les trajets entre régions voisines se calculent directement.
 * Les tuiles de deux constructions différentes ne doivent JAMAIS être mélangées (les identifiants de tronçons
 * changent) : une nouvelle version d'un jeu est donc téléchargée en entier dans un nouveau dossier, puis remplace l'ancien.
 *
 * Disposition : valhalla/<jeu>/<version>/tiles/… et valhalla/<jeu>/<version>/packs/<région>.lst
 */
class RoutingTiles(private val context: Context, private val http: OkHttpClient, private val baseUrl: () -> String) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; encodeDefaults = true }
    val root = File(context.getExternalFilesDir(null) ?: context.filesDir, "valhalla").apply { mkdirs() }
    private val stateFile = File(root, "state.json")
    private val cache = File(context.cacheDir, "valhalla-dl").apply { mkdirs() }
    private val lock = Mutex()

    private val _state = MutableStateFlow(readState())
    val state: StateFlow<TilesState> = _state.asStateFlow()

    /** Travail en cours affiché dans « Cartes hors ligne » (texte, avancement), ou null. */
    val busy = MutableStateFlow<Pair<String, Float>?>(null)
    /** Dernière erreur ou dernier résultat d'une action lancée depuis l'écran. */
    val message = MutableStateFlow<String?>(null)

    /** Lance [block] en arrière-plan avec l'avancement dans [busy] (une action à la fois). */
    fun launch(scope: kotlinx.coroutines.CoroutineScope, block: suspend (Progress) -> String?) {
        if (busy.value != null) return
        busy.value = "Réseau routier…" to 0f
        message.value = null
        scope.launch(Dispatchers.IO) {
            try { message.value = block { l, f -> busy.value = l to f } }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Throwable) { message.value = e.message ?: "Erreur" }
            finally { busy.value = null }
        }
    }

    /** Appelé après chaque changement de tuiles : l'application rouvre les moteurs Valhalla. */
    var onChanged: (() -> Unit)? = null

    private fun readState(): TilesState = runCatching { json.decodeFromString(TilesState.serializer(), stateFile.readText()) }.getOrDefault(TilesState())

    private fun save(s: TilesState) {
        val tmp = File(root, "state.json.tmp")
        tmp.writeText(json.encodeToString(TilesState.serializer(), s))
        check(tmp.renameTo(stateFile) || run { stateFile.delete(); tmp.renameTo(stateFile) })
        _state.value = s
    }

    fun datasetOf(regionId: String): String? = _state.value.packs[regionId]
    fun hasRouting(regionId: String) = datasetOf(regionId) != null
    fun versionOf(dataset: String): TilesDataset? = _state.value.datasets[dataset]

    /** Dossiers de tuiles à ouvrir : jeu -> dossier. */
    fun tileDirs(): Map<String, File> = _state.value.datasets.mapNotNull { (id, d) ->
        val dir = File(root, "$id/${d.version}/tiles")
        if (dir.isDirectory) id to dir else null
    }.toMap()

    fun crossings(): List<Crossing> = _state.value.crossings.map { Crossing(it.a, it.b, LatLon(it.lat, it.lon), it.cls) }

    private fun manifestUrl(): String = baseUrl().trimEnd('/') + "/releases/latest/download/manifest.json"
    private fun assetUrl(tag: String, file: String) = baseUrl().trimEnd('/') + "/releases/download/$tag/$file"

    /** Dernier manifeste publié. */
    suspend fun fetchManifest(): TilesManifest = lock.withLock { fetchManifestUnlocked() }

    /** Jeux de tuiles installés pour lesquels une version plus récente est publiée. */
    fun outdated(m: TilesManifest): List<String> = _state.value.datasets.filter { (id, d) ->
        val remote = m.datasets[id]?.version ?: return@filter false
        remote > d.version
    }.keys.toList()

    fun interface Progress { fun update(label: String, fraction: Float) }

    /**
     * Installe le réseau routier d'une région. Si le jeu de tuiles installé est plus ancien que celui publié,
     * tout le jeu (toutes ses régions) passe à la nouvelle version, pour ne jamais mélanger deux constructions.
     */
    suspend fun installRegion(regionId: String, progress: Progress) = lock.withLock {
        val m = fetchManifestUnlocked()
        val pack = m.packs[regionId] ?: throw IOException("Pas de réseau routier publié pour cette région.")
        val ds = pack.dataset
        val remote = m.datasets[ds] ?: throw IOException("Jeu de tuiles « $ds » absent du manifeste.")
        val cur = _state.value.datasets[ds]
        if (cur != null && cur.version == remote.version) {
            if (_state.value.packs[regionId] == ds && File(root, "$ds/${cur.version}/packs/$regionId.lst").exists()) return@withLock
            val dir = File(root, "$ds/${cur.version}")
            downloadPack(m, regionId, pack, dir, progress, 0f, 1f)
            save(_state.value.copy(packs = _state.value.packs + (regionId to ds), crossings = m.crossings))
        } else {
            val regions = (_state.value.packs.filterValues { it == ds }.keys + regionId).distinct()
            switchDataset(m, ds, regions, progress)
        }
        onChanged?.invoke()
    }

    /** Passe tous les jeux de tuiles installés à la dernière version publiée. Renvoie les jeux mis à jour. */
    suspend fun updateAll(progress: Progress): List<String> = lock.withLock {
        val m = fetchManifestUnlocked()
        val todo = outdated(m)
        for ((i, ds) in todo.withIndex()) {
            val regions = _state.value.packs.filterValues { it == ds }.keys.filter { m.packs[it]?.dataset == ds }
            switchDataset(m, ds, regions) { l, f -> progress.update(l, (i + f) / todo.size) }
        }
        if (_state.value.crossings != m.crossings) save(_state.value.copy(crossings = m.crossings))
        if (todo.isNotEmpty()) onChanged?.invoke()
        todo
    }

    private suspend fun fetchManifestUnlocked(): TilesManifest = withContext(Dispatchers.IO) {
        require(baseUrl().isNotBlank()) { "Adresse des tuiles non configurée (Réglages)." }
        http.newCall(Request.Builder().url(manifestUrl()).header("Cache-Control", "no-cache").build()).execute().use { rsp ->
            if (rsp.code == 404) throw IOException("Aucun réseau routier publié pour l'instant sur GitHub. La première construction prend quelques heures.")
            if (!rsp.isSuccessful) throw IOException("Manifeste des tuiles inaccessible (HTTP ${rsp.code})")
            json.decodeFromString(TilesManifest.serializer(), rsp.body!!.string()).also { require(it.format == 1) { "Format de tuiles trop récent : mettez à jour l'application." } }
        }.also { m -> save(_state.value.copy(checkedAt = System.currentTimeMillis(), latestTag = m.tag)) }
    }

    /** Nouvelle version d'un jeu : toutes ses régions dans un nouveau dossier, puis bascule et suppression de l'ancien. */
    private suspend fun switchDataset(m: TilesManifest, ds: String, regions: List<String>, progress: Progress) {
        val remote = m.datasets.getValue(ds)
        val dir = File(root, "$ds/${remote.version}")
        val total = regions.sumOf { m.packs[it]?.bytes ?: 0L }.coerceAtLeast(1)
        var done = 0L
        for (r in regions) {
            val p = m.packs[r] ?: continue
            if (!File(dir, "packs/$r.lst").exists()) downloadPack(m, r, p, dir, progress, done.toFloat() / total, p.bytes.toFloat() / total)
            done += p.bytes
        }
        val old = _state.value.datasets[ds]
        val packs = _state.value.packs.filterValues { it != ds } + regions.filter { m.packs[it] != null }.associateWith { ds }
        save(_state.value.copy(datasets = _state.value.datasets + (ds to remote), packs = packs, crossings = m.crossings))
        // L'ancien dossier est supprimé après la réouverture des moteurs (ils peuvent encore lire ses tuiles)
        if (old != null && old.version != remote.version) {
            onChanged?.invoke()
            File(root, "$ds/${old.version}").deleteRecursively()
        }
    }

    /** Télécharge, vérifie et décompresse le paquet d'une région dans [dir]. */
    private suspend fun downloadPack(m: TilesManifest, regionId: String, p: TilesPack, dir: File, progress: Progress, start: Float, weight: Float) {
        val name = p.file.substringAfterLast('/')
        require(name.matches(Regex("[A-Za-z0-9._-]+"))) { "Nom de paquet invalide" }
        val part = File(cache, "${m.tag}-$name")
        val label = "Réseau routier : téléchargement"
        download(assetUrl(m.tag, name), part) { f -> progress.update(label, start + weight * 0.8f * f) }
        currentCoroutineContext().ensureActive()
        if (p.sha256.isNotBlank()) {
            val sum = runInterruptible { sha256(part) }
            if (!sum.equals(p.sha256, ignoreCase = true)) { part.delete(); throw IOException("Paquet de tuiles abîmé (somme de contrôle). Réessayez.") }
        }
        progress.update("Réseau routier : installation", start + weight * 0.85f)
        val tiles = File(dir, "tiles").apply { mkdirs() }
        val list = runInterruptible { extract(part, tiles) }
        File(dir, "packs").mkdirs()
        val lst = File(dir, "packs/$regionId.lst")
        File(lst.path + ".tmp").apply { writeText(list.joinToString("\n")); renameTo(lst) }
        part.delete()
        progress.update("Réseau routier : installé", start + weight)
    }

    /** Décompresse un .tar.gz de tuiles ; renvoie les chemins relatifs des tuiles. */
    private fun extract(archive: File, tiles: File): List<String> {
        val out = ArrayList<String>()
        val safe = Regex("[0-9]+(/[0-9]+)*\\.gph")
        TarArchiveInputStream(GzipCompressorInputStream(archive.inputStream().buffered(1 shl 16))).use { tar ->
            val buf = ByteArray(1 shl 16)
            while (true) {
                if (Thread.interrupted()) throw InterruptedException()
                val e = tar.nextEntry ?: break
                if (e.isDirectory) continue
                val rel = e.name.removePrefix("./").removePrefix("tiles/")
                if (!rel.matches(safe)) continue
                val f = File(tiles, rel)
                f.parentFile?.mkdirs()
                val tmp = File(f.path + ".tmp")
                FileOutputStream(tmp).use { o -> while (true) { val n = tar.read(buf); if (n < 0) break; o.write(buf, 0, n) } }
                if (!tmp.renameTo(f)) { f.delete(); check(tmp.renameTo(f)) }
                out += rel
            }
        }
        return out
    }

    /** Supprime le réseau routier d'une région ; les tuiles communes avec d'autres régions sont gardées. */
    suspend fun removeRegion(regionId: String) = lock.withLock {
        withContext(Dispatchers.IO) {
            val ds = _state.value.packs[regionId] ?: return@withContext
            val ver = _state.value.datasets[ds]?.version ?: return@withContext
            val dir = File(root, "$ds/$ver")
            val others = _state.value.packs.filter { it.value == ds && it.key != regionId }.keys
            val keep = HashSet<String>()
            others.forEach { o -> File(dir, "packs/$o.lst").takeIf { it.exists() }?.readLines()?.let { keep += it } }
            var s = _state.value.copy(packs = _state.value.packs - regionId)
            if (others.isEmpty()) {
                s = s.copy(datasets = s.datasets - ds)
                save(s); onChanged?.invoke()
                File(root, ds).deleteRecursively()
            } else {
                save(s); onChanged?.invoke()
                File(dir, "packs/$regionId.lst").takeIf { it.exists() }?.readLines()?.forEach { rel -> if (rel !in keep) File(dir, "tiles/$rel").delete() }
                File(dir, "packs/$regionId.lst").delete()
            }
        }
    }

    /** Place occupée par le réseau routier (octets). */
    fun sizeBytes(): Long = root.walkBottomUp().filter { it.isFile }.sumOf { it.length() }

    private suspend fun download(url: String, out: File, onProgress: (Float) -> Unit) {
        var attempt = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            try {
                val part = File(out.path + ".part")
                if (out.exists()) return
                runInterruptible { downloadOnce(url, part, onProgress) }
                check(part.renameTo(out))
                return
            } catch (e: IOException) {
                if (++attempt >= 6) throw IOException("Téléchargement du réseau routier impossible : ${e.message}", e)
                kotlinx.coroutines.delay(minOf(60_000L, 3_000L shl attempt))
            }
        }
    }

    private fun downloadOnce(url: String, part: File, onProgress: (Float) -> Unit) {
        val already = if (part.exists()) part.length() else 0L
        val req = Request.Builder().url(url).apply { if (already > 0) header("Range", "bytes=$already-") }.build()
        http.newCall(req).execute().use { rsp ->
            if (rsp.code == 416) return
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

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().buffered(1 shl 16).use { i -> val b = ByteArray(1 shl 16); while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        /** Dépôt GitHub qui publie les tuiles chaque semaine. */
        const val DEFAULT_BASE = "https://github.com/lalumieremonde-coder/navgpspro"
    }
}

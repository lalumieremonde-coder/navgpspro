package fr.navgps.app.data

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

/** Validation de l'adresse du serveur de cartes saisie dans les Réglages. */
object CatalogUrl {
    const val INVALID_MESSAGE =
        "Adresse invalide : elle doit commencer par https:// (exemple : https://exemple.fr/navgps/). Laissez le champ vide si vous n'avez pas de serveur."

    /**
     * Renvoie l'URL complète du fichier regions.json, ou null si l'adresse n'est pas une URL http(s) valide.
     * Accepte l'adresse d'un dossier (« https://exemple.fr/navgps/ ») ou du fichier lui-même.
     */
    fun normalize(raw: String): String? {
        val t = raw.trim()
        if (t.isEmpty()) return null
        val u = t.toHttpUrlOrNull() ?: return null
        if (u.host.isBlank() || !u.host.contains('.') && u.host != "localhost") return null
        val s = u.toString()
        return if (s.endsWith(".json")) s else s.trimEnd('/') + "/regions.json"
    }

    fun isValidOrEmpty(raw: String) = raw.isBlank() || normalize(raw) != null
}

/** Description d'une région (catalogue en ligne et fichier region.json du paquet). */
@Serializable
data class RegionInfo(
    val id: String,
    val name: String,
    val url: String = "",
    val sizeMb: Int = 0,
    /** [ouest, sud, est, nord] */
    val bbox: List<Double> = emptyList(),
    /** date des données OSM, AAAA-MM-JJ : sert à détecter les mises à jour */
    val date: String = "",
    val description: String = "",
    /** Rubrique d'affichage (France métropolitaine, Outre-mer, Pays voisins). */
    val group: String = "",
    /** Taille des données OpenStreetMap à télécharger (Mo), pour l'avertissement de taille. */
    val pbfMb: Int = 0,
    /** Extraits Geofabrik (chemins) composant la région. */
    val sources: List<String> = emptyList(),
    /** Départements de la Base Adresse Nationale. */
    val ban: List<String> = emptyList(),
    /** Schéma des tuiles : « openmaptiles » (paquets Planetiler) ou « protomaps » (régions construites sur le téléphone). */
    val tileSchema: String = "openmaptiles",
)

@Serializable
data class RegionCatalog(val version: Int = 1, val regions: List<RegionInfo> = emptyList())

data class InstalledRegion(val info: RegionInfo, val dir: File) {
    val pmtiles get() = File(dir, "map.pmtiles")
    val graphDir get() = File(dir, "graph")
    val searchDb get() = File(dir, "search.db")
    val junctionsDb get() = File(dir, "junctions.db")
    /** Relief (tuiles d'altitude) : absent des régions installées avant la 0.9. */
    val terrain get() = File(dir, "terrain.pmtiles")
    val sizeBytes: Long get() = dir.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
}

sealed class DownloadState {
    data class Running(val progress: Float, val phase: String) : DownloadState()
    data class Failed(val message: String) : DownloadState()
}

/**
 * Gestion des régions hors ligne : catalogue, téléchargement (avec reprise),
 * import d'un paquet local, suppression, mises à jour.
 *
 * Paquet de région (.zip) : region.json, map.pmtiles, graph/…, search.db
 */
class RegionRepository(private val context: Context, private val http: OkHttpClient) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    val root = File(context.getExternalFilesDir(null) ?: context.filesDir, "regions").apply { mkdirs() }
    private val cache = File(context.cacheDir, "downloads").apply { mkdirs() }

    private val _installed = MutableStateFlow(scan())
    val installed: StateFlow<List<InstalledRegion>> = _installed.asStateFlow()

    private val _downloads = MutableStateFlow<Map<String, DownloadState>>(emptyMap())
    val downloads: StateFlow<Map<String, DownloadState>> = _downloads.asStateFlow()

    private fun scan(): List<InstalledRegion> =
        root.listFiles()?.filter { it.isDirectory && File(it, "region.json").exists() }?.mapNotNull { dir ->
            runCatching { InstalledRegion(json.decodeFromString(RegionInfo.serializer(), File(dir, "region.json").readText()), dir) }.getOrNull()
        }?.sortedBy { it.info.name } ?: emptyList()

    fun refreshInstalled() { _installed.value = scan() }

    /** Liste des régions intégrée à l'application (assets/regions_builtin.json). */
    val builtin: List<RegionInfo> by lazy {
        runCatching {
            context.assets.open("regions_builtin.json").use { input ->
                json.decodeFromString(RegionCatalog.serializer(), input.readBytes().decodeToString()).regions
            }
        }.getOrDefault(emptyList())
    }

    /** Nom du fichier paquet attendu pour une région. */
    fun packageFileName(id: String) = "$id.zip"

    suspend fun fetchCatalog(url: String): Result<RegionCatalog> = withContext(Dispatchers.IO) {
        runCatching {
            require(url.isNotBlank()) { "Aucun serveur de cartes configuré." }
            val catalogUrl = CatalogUrl.normalize(url) ?: error(CatalogUrl.INVALID_MESSAGE)
            http.newCall(Request.Builder().url(catalogUrl).build()).execute().use { rsp ->
                if (!rsp.isSuccessful) error("Catalogue inaccessible (HTTP ${rsp.code})")
                val cat = json.decodeFromString(RegionCatalog.serializer(), rsp.body!!.string())
                // Résoudre les URL relatives par rapport au catalogue
                val base = catalogUrl.substringBeforeLast('/') + "/"
                cat.copy(regions = cat.regions.map { r ->
                    if (r.url.startsWith("http")) r else r.copy(url = base + r.url)
                })
            }
        }
    }

    fun hasUpdate(remote: RegionInfo): Boolean {
        val local = _installed.value.firstOrNull { it.info.id == remote.id } ?: return false
        return remote.date > local.info.date
    }

    /** Télécharge puis installe une région. Reprend un téléchargement interrompu. */
    suspend fun download(region: RegionInfo): Result<Unit> = withContext(Dispatchers.IO) {
        val part = File(cache, "${region.id}.zip.part")
        runCatching {
            setState(region.id, DownloadState.Running(0f, "Téléchargement"))
            val already = if (part.exists()) part.length() else 0L
            val req = Request.Builder().url(region.url).apply {
                if (already > 0) header("Range", "bytes=$already-")
            }.build()
            http.newCall(req).execute().use { rsp ->
                if (!rsp.isSuccessful) error("HTTP ${rsp.code}")
                val append = rsp.code == 206
                val body = rsp.body ?: error("réponse vide")
                val total = (if (append) already else 0L) + body.contentLength().coerceAtLeast(0)
                var done = if (append) already else 0L
                java.io.FileOutputStream(part, append).use { out ->
                    body.byteStream().use { input ->
                        val buf = ByteArray(1 shl 16)
                        var last = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            if (done - last > 1_000_000 && total > 0) {
                                last = done
                                setState(region.id, DownloadState.Running(done.toFloat() / total * 0.85f, "Téléchargement"))
                            }
                        }
                    }
                }
            }
            setState(region.id, DownloadState.Running(0.86f, "Installation"))
            part.inputStream().use { install(it, region) }
            part.delete()
            clearState(region.id)
        }.onFailure { e ->
            setState(region.id, DownloadState.Failed(e.message ?: "Erreur de téléchargement"))
        }
    }

    /** Import d'un paquet .zip choisi par l'utilisateur (sans Internet). */
    suspend fun importZip(uri: Uri): Result<RegionInfo> = withContext(Dispatchers.IO) {
        runCatching {
            setState("import", DownloadState.Running(0.1f, "Import"))
            val info = context.contentResolver.openInputStream(uri)?.use { install(it, null) }
                ?: error("Fichier illisible")
            clearState("import")
            info
        }.onFailure { e -> setState("import", DownloadState.Failed(e.message ?: "Import impossible")) }
    }

    private fun install(stream: InputStream, expected: RegionInfo?): RegionInfo {
        val tmp = File(root, ".installing-${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            ZipInputStream(stream.buffered(1 shl 16)).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    val out = File(tmp, e.name)
                    if (!out.canonicalPath.startsWith(tmp.canonicalPath + File.separator)) continue
                    if (e.isDirectory) out.mkdirs() else {
                        out.parentFile?.mkdirs()
                        out.outputStream().use { zip.copyTo(it, 1 shl 16) }
                    }
                }
            }
            // Le paquet peut contenir un dossier racine unique : le remonter
            val content = tmp.listFiles()?.singleOrNull()?.takeIf { it.isDirectory && File(it, "region.json").exists() } ?: tmp
            val infoFile = File(content, "region.json")
            require(infoFile.exists()) { "Paquet invalide : region.json manquant" }
            require(File(content, "map.pmtiles").exists()) { "Paquet invalide : map.pmtiles manquant" }
            var info = json.decodeFromString(RegionInfo.serializer(), infoFile.readText())
            if (expected != null) {
                // Le catalogue fait foi pour l'URL et la date
                info = info.copy(url = expected.url, date = expected.date.ifBlank { info.date })
                infoFile.writeText(json.encodeToString(RegionInfo.serializer(), info))
            }
            return installDir(content, info)
        } finally {
            tmp.deleteRecursively()
        }
    }

    /** Installe un dossier de région complet (déplacé, pas copié). */
    fun installDir(content: File, info0: RegionInfo): RegionInfo {
        val info = info0
        File(content, "region.json").writeText(json.encodeToString(RegionInfo.serializer(), info))
        require(info.id.matches(Regex("[a-z0-9_-]+"))) { "Identifiant de région invalide" }
        val target = File(root, info.id)
        onBeforeReplace?.invoke(info.id)
        target.deleteRecursively()
        if (!content.renameTo(target)) {
            content.copyRecursively(target, overwrite = true)
            content.deleteRecursively()
        }
        refreshInstalled()
        onInstalled?.invoke(info.id)
        return info
    }

    /**
     * Mise à jour d'une région installée : chaque fichier ou dossier de [content] remplace son homologue,
     * le reste est gardé. Les graphes et bases sont fermés avant et rouverts après.
     */
    fun replaceFiles(id: String, content: File, info: RegionInfo) {
        val target = File(root, id)
        require(target.isDirectory) { "Région non installée" }
        onBeforeReplace?.invoke(id)
        try {
            content.listFiles()?.forEach { f ->
                val dst = File(target, f.name)
                dst.deleteRecursively()
                if (!f.renameTo(dst)) { f.copyRecursively(dst, overwrite = true); f.deleteRecursively() }
            }
            File(target, "region.json").writeText(json.encodeToString(RegionInfo.serializer(), info))
        } finally {
            refreshInstalled()
            onInstalled?.invoke(id)
        }
    }

    fun setState(id: String, s: DownloadState) = _downloads.update { it + (id to s) }

    /** Rappels pour fermer/rouvrir les graphes et bases avant/après remplacement. */
    var onBeforeReplace: ((String) -> Unit)? = null
    var onInstalled: ((String) -> Unit)? = null
    /** Après suppression d'une région (réseau routier Valhalla à libérer). */
    var onDeleted: ((String) -> Unit)? = null

    fun delete(id: String) {
        onBeforeReplace?.invoke(id)
        File(root, id).deleteRecursively()
        File(cache, "$id.zip.part").delete()
        refreshInstalled()
        onDeleted?.invoke(id)
    }

    fun clearState(id: String) = _downloads.update { it - id }

}

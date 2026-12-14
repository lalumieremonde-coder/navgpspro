package fr.navgps.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

/**
 * Régions toutes prêtes, préparées chaque semaine sur GitHub (workflow « Données des régions ») :
 * index des adresses et des lieux, carrefours/panneaux/radars/stations/aires/péages, fond de carte, relief.
 * Le téléphone ne fait que télécharger ces fichiers (plus aucun calcul long).
 */
@Serializable
data class RegionIndex(val format: Int = 1, val tag: String = "", val built: String = "", val regions: Map<String, RegionPackEntry> = emptyMap())

@Serializable
data class RegionPackEntry(val bbox: List<Double> = emptyList(), val osmDate: String = "", val files: Map<String, RegionPackFile> = emptyMap()) {
    /** Une région est « prête » si ses fichiers indispensables sont publiés. */
    val complete: Boolean get() = REQUIRED.all { it in files }

    companion object { val REQUIRED = listOf("search.db", "junctions.db", "map.pmtiles") }
}

@Serializable
data class RegionPackFile(
    val bytes: Long = 0, val sha256: String = "", val gzip: Boolean = false, val download: Long = 0,
    val urls: List<String> = emptyList(), val version: String = "",
)

class RegionPacks(private val http: OkHttpClient, private val baseUrl: () -> String) {
    private val json = Json { ignoreUnknownKeys = true }
    @Volatile private var cached: Pair<Long, RegionIndex>? = null

    private fun indexUrl() = baseUrl().trimEnd('/') + "/releases/download/regions-index/regions.json"

    /** Index des régions prêtes (gardé 10 minutes). */
    suspend fun index(force: Boolean = false): RegionIndex = withContext(Dispatchers.IO) {
        cached?.takeIf { !force && System.currentTimeMillis() - it.first < 600_000 }?.let { return@withContext it.second }
        val text = http.newCall(Request.Builder().url(indexUrl()).build()).execute().use { r ->
            if (r.code == 404) return@withContext RegionIndex() // pas encore de publication
            if (!r.isSuccessful) throw IOException("Index des régions inaccessible (HTTP ${r.code})")
            r.body?.string() ?: ""
        }
        json.decodeFromString(RegionIndex.serializer(), text).also { cached = System.currentTimeMillis() to it }
    }

    /** Entrée d'une région prête, ou null (pas encore publiée, pas de réseau…). */
    suspend fun entryFor(id: String): RegionPackEntry? = runCatching { index().regions[id] }.getOrNull()?.takeIf { it.complete }

    /** Fichiers installés d'une région (nom -> SHA-256), dans pack.json. */
    fun installedHashes(regionDir: File): Map<String, String> = runCatching {
        json.decodeFromString(PackState.serializer(), File(regionDir, PACK_STATE).readText()).files
    }.getOrDefault(emptyMap())

    fun writeHashes(dir: File, files: Map<String, String>) {
        File(dir, PACK_STATE).writeText(json.encodeToString(PackState.serializer(), PackState(files)))
    }

    /** Fichiers à télécharger pour mettre à jour une région installée. */
    fun changed(entry: RegionPackEntry, regionDir: File, names: Collection<String>): List<String> {
        val have = installedHashes(regionDir)
        return names.filter { n -> entry.files[n]?.let { f -> have[n] != f.sha256 || !File(regionDir, n).exists() } == true }
    }

    /**
     * Télécharge [name] dans [dir] : morceaux mis bout à bout (reprise possible), décompression, contrôle SHA-256.
     */
    suspend fun fetch(entry: RegionPackEntry, name: String, dir: File, work: File, onProgress: (Float) -> Unit) {
        val f = entry.files[name] ?: throw IOException("$name absent de la publication")
        work.mkdirs()
        val total = f.urls.size.coerceAtLeast(1)
        val parts = f.urls.mapIndexed { k, url ->
            val part = File(work, "$name.${f.version}.p$k")
            download(url, part) { x -> onProgress(0.9f * (k + x) / total) }
            part
        }
        val out = File(dir, name)
        val tmp = File(dir, "$name.part")
        runInterruptible {
            val joined = java.io.SequenceInputStream(java.util.Collections.enumeration(parts.map { it.inputStream().buffered(1 shl 16) }))
            val input = if (f.gzip) GZIPInputStream(joined, 1 shl 16) else joined
            val md = MessageDigest.getInstance("SHA-256")
            input.use { inp ->
                tmp.outputStream().buffered(1 shl 16).use { o ->
                    val buf = ByteArray(1 shl 16)
                    while (true) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        md.update(buf, 0, n); o.write(buf, 0, n)
                    }
                }
            }
            val sha = md.digest().joinToString("") { "%02x".format(it) }
            if (f.sha256.isNotEmpty() && sha != f.sha256) { tmp.delete(); parts.forEach { it.delete(); File(it.path + ".ok").delete() }; throw IOException("$name : fichier abîmé, à retélécharger") }
        }
        out.delete(); check(tmp.renameTo(out)) { "Impossible d'installer $name" }
        parts.forEach { it.delete(); File(it.path + ".ok").delete() }
        onProgress(1f)
    }

    private suspend fun download(url: String, out: File, onProgress: (Float) -> Unit) {
        var lastError: Exception? = null
        for (attempt in 1..5) {
            currentCoroutineContext().ensureActive()
            try { runInterruptible { downloadOnce(url, out, onProgress) }; return } catch (e: IOException) {
                lastError = e
                kotlinx.coroutines.delay(2_000L * attempt)
            }
        }
        throw IOException("Téléchargement impossible : ${lastError?.message}", lastError)
    }

    /** Reprend un téléchargement interrompu (en-tête Range) ; [out] complet = déjà fait. */
    private fun downloadOnce(url: String, out: File, onProgress: (Float) -> Unit) {
        val done = File(out.path + ".ok")
        if (done.exists() && out.exists()) { onProgress(1f); return }
        val have = if (out.exists()) out.length() else 0L
        val req = Request.Builder().url(url).apply { if (have > 0) header("Range", "bytes=$have-") }.build()
        http.newCall(req).execute().use { r ->
            if (r.code == 416) { done.writeText("1"); return }
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            val append = r.code == 206 && have > 0
            val body = r.body ?: throw IOException("Réponse vide")
            val total = (if (append) have else 0L) + body.contentLength().coerceAtLeast(0)
            var got = if (append) have else 0L
            java.io.FileOutputStream(out, append).use { o ->
                body.byteStream().use { inp ->
                    val buf = ByteArray(1 shl 16)
                    var last = 0L
                    while (true) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        o.write(buf, 0, n); got += n
                        if (total > 0 && got - last > 1_000_000) { last = got; onProgress(got.toFloat() / total) }
                    }
                }
            }
            if (total > 0 && got < total) throw IOException("connexion interrompue")
        }
        done.writeText("1")
        onProgress(1f)
    }

    @Serializable
    private data class PackState(val files: Map<String, String> = emptyMap())

    companion object {
        const val PACK_STATE = "pack.json"
        /** Ordre de téléchargement (le plus utile d'abord). */
        val ALL = listOf("map.pmtiles", "search.db", "junctions.db", "terrain.pmtiles")
    }
}

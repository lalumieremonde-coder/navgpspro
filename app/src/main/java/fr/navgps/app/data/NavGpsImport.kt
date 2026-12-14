package fr.navgps.app.data

import android.content.Context
import android.net.Uri
import android.os.StatFs
import fr.navgps.app.NavGpsApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

/**
 * Reprise des cartes déjà installées dans NavGPS (version GraphHopper, 1.4.1 ou plus) : fond de carte, relief, adresses
 * et lieux, carrefours, données OpenStreetMap gardées pour les mises à jour rapides. Seul le réseau routier (Valhalla)
 * est ensuite téléchargé. Les fichiers passent par le fournisseur de NavGPS, réservé aux applications de même signature.
 *
 * Déplacer : chaque région copiée est aussitôt supprimée de NavGPS (pas de double ; il suffit de la place d'une région).
 * Copier : NavGPS garde aussi ses cartes (secours), au prix de la place en double.
 */
class NavGpsImport(private val context: Context) {
    private val app get() = context.applicationContext as NavGpsApp
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    data class Remote(val info: RegionInfo, val infoJson: String, val files: List<Pair<String, Long>>, val bytes: Long, val busy: Boolean)

    val busy = MutableStateFlow<Pair<String, Float>?>(null)
    val message = MutableStateFlow<String?>(null)
    /** Régions de NavGPS pas encore dans NavGPS Pro (null : NavGPS absent ou trop ancien). */
    val available = MutableStateFlow<List<Remote>?>(null)

    /** Interroge NavGPS (rapide). */
    fun refresh() {
        val list = runCatching { query() }.getOrNull()
        val mine = app.regions.installed.value.map { it.info.id }.toSet()
        available.value = list?.filter { it.info.id !in mine }
    }

    private fun query(): List<Remote>? {
        val cr = context.contentResolver
        cr.query(Uri.parse("content://$AUTHORITY/regions"), null, null, null, null)?.use { c ->
            val out = ArrayList<Remote>()
            while (c.moveToNext()) {
                val infoJson = c.getString(2)
                val info = runCatching { json.decodeFromString(RegionInfo.serializer(), infoJson) }.getOrNull() ?: continue
                val files = c.getString(3).split('\n').filter { it.contains('|') }.map { l ->
                    l.substringBeforeLast('|') to (l.substringAfterLast('|').toLongOrNull() ?: 0L)
                }
                out += Remote(info, infoJson, files, c.getLong(4), c.getInt(5) != 0)
            }
            return out
        }
        return null
    }

    fun freeBytes(): Long = StatFs((context.getExternalFilesDir(null) ?: context.filesDir).path).availableBytes

    /** Reprend les régions [ids] (une à une), puis télécharge leur réseau routier Valhalla. */
    fun start(scope: CoroutineScope, ids: List<String>, move: Boolean) {
        if (busy.value != null) return
        busy.value = "Reprise des cartes de NavGPS" to 0f
        message.value = null
        scope.launch(Dispatchers.IO) {
            val done = ArrayList<String>(); val failed = ArrayList<String>()
            try {
                val remotes = query().orEmpty().filter { it.info.id in ids }
                for ((i, r) in remotes.withIndex()) {
                    val base = i.toFloat() / remotes.size; val w = 1f / remotes.size
                    try {
                        if (r.busy) throw IOException("une préparation est en cours dans NavGPS")
                        importOne(r) { l, f -> busy.value = "${r.info.name} : $l" to (base + w * f) }
                        if (move) runCatching {
                            context.contentResolver.call(Uri.parse("content://$AUTHORITY"), "delete", r.info.id, null)
                        }
                        done += r.info.name
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e
                    } catch (e: Throwable) { failed += "${r.info.name} : ${e.message}" }
                }
            } finally {
                busy.value = null
                refresh()
                message.value = buildString {
                    if (done.isNotEmpty()) append("Repris de NavGPS : ${done.joinToString(", ")}." + if (move) " La place a été libérée dans NavGPS." else "")
                    if (failed.isNotEmpty()) { if (isNotEmpty()) append("\n"); append("Non repris : " + failed.joinToString(" ; ")) }
                }.ifBlank { null }
            }
        }
    }

    private suspend fun importOne(r: Remote, progress: (String, Float) -> Unit) {
        val need = r.bytes + 200_000_000L
        if (freeBytes() < need) throw IOException("place insuffisante (il faut ${need / 1_000_000} Mo libres)")
        val pkg = File(app.regions.root.parentFile, "regions-import/${r.info.id}").apply { deleteRecursively(); mkdirs() }
        try {
            val total = r.bytes.coerceAtLeast(1)
            var copied = 0L
            val buf = ByteArray(1 shl 16)
            for ((rel, size) in r.files) {
                currentCoroutineContext().ensureActive()
                if (rel == "region.json" || rel.contains("..")) continue
                val out = File(pkg, rel).apply { parentFile?.mkdirs() }
                val uri = Uri.parse("content://$AUTHORITY/file/${r.info.id}/" + rel.split('/').joinToString("/") { Uri.encode(it) })
                context.contentResolver.openInputStream(uri)?.use { input ->
                    out.outputStream().use { o ->
                        var last = 0L
                        while (true) {
                            val n = input.read(buf); if (n < 0) break
                            o.write(buf, 0, n); copied += n
                            if (copied - last > 4_000_000) { last = copied; progress("copie", 0.8f * copied / total) }
                        }
                    }
                } ?: throw IOException("fichier illisible : $rel")
                if (out.length() != size) throw IOException("copie incomplète : $rel")
            }
            // Installation (comme une région préparée ici), puis réseau routier Valhalla
            progress("installation", 0.82f)
            app.regions.installDir(pkg, r.info)
            runCatching { app.routingTiles.installRegion(r.info.id) { l, f -> progress(l.lowercase(), 0.82f + 0.18f * f) } }
                .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
        } finally {
            pkg.deleteRecursively()
        }
    }

    companion object {
        const val AUTHORITY = "fr.navgps.app.maps"
    }
}

package fr.navgps.app.voice

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream

/** Téléchargement et stockage local des voix Piper. */
class VoiceStore(context: Context, private val http: OkHttpClient) {
    private val root = File(context.getExternalFilesDir(null) ?: context.filesDir, "voices").apply { mkdirs() }

    /** Progression des téléchargements en cours : archive -> 0..1 */
    private val _progress = MutableStateFlow<Map<String, Float>>(emptyMap())
    val progress: StateFlow<Map<String, Float>> = _progress.asStateFlow()

    private val _installed = MutableStateFlow(scanInstalled())
    val installed: StateFlow<Set<String>> = _installed.asStateFlow()

    private fun scanInstalled(): Set<String> =
        root.listFiles()?.filter { File(it, ".complete").exists() }?.map { it.name }?.toSet() ?: emptySet()

    fun installedDir(info: VoiceInfo): File? =
        File(root, info.archive).takeIf { File(it, ".complete").exists() }

    fun isInstalled(info: VoiceInfo) = info.archive in _installed.value

    suspend fun download(info: VoiceInfo): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val target = File(root, info.archive)
            val tmp = File(root, "${info.archive}.part").apply { deleteRecursively(); mkdirs() }
            val req = Request.Builder().url(info.url).build()
            http.newCall(req).execute().use { rsp ->
                if (!rsp.isSuccessful) error("HTTP ${rsp.code}")
                val body = rsp.body ?: error("réponse vide")
                val total = body.contentLength().takeIf { it > 0 } ?: (info.approxSizeMb * 1_000_000L)
                val counting = CountingInputStream(body.byteStream()) { read ->
                    _progress.update { it + (info.archive to (read.toFloat() / total).coerceIn(0f, 0.99f)) }
                }
                TarArchiveInputStream(BZip2CompressorInputStream(BufferedInputStream(counting, 1 shl 16))).use { tar ->
                    while (true) {
                        val entry = tar.nextEntry ?: break
                        // Retirer le dossier racine de l'archive et refuser les chemins hors du dossier cible
                        val rel = entry.name.substringAfter('/', "")
                        if (rel.isEmpty()) continue
                        val out = File(tmp, rel)
                        if (!out.canonicalPath.startsWith(tmp.canonicalPath + File.separator)) continue
                        if (entry.isDirectory) out.mkdirs() else {
                            out.parentFile?.mkdirs()
                            out.outputStream().use { tar.copyTo(it) }
                        }
                    }
                }
            }
            File(tmp, ".complete").writeText(info.id)
            target.deleteRecursively()
            if (!tmp.renameTo(target)) error("impossible d'installer la voix")
            _installed.value = scanInstalled()
        }.also {
            _progress.update { it - info.archive }
        }
    }

    fun delete(info: VoiceInfo) {
        File(root, info.archive).deleteRecursively()
        _installed.value = scanInstalled()
    }

    private class CountingInputStream(input: InputStream, val onRead: (Long) -> Unit) : FilterInputStream(input) {
        private var count = 0L
        private var lastReport = 0L
        override fun read(): Int = super.read().also { if (it >= 0) bump(1) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) bump(it.toLong()) }
        private fun bump(n: Long) {
            count += n
            if (count - lastReport > 256_000) { lastReport = count; onRead(count) }
        }
    }
}

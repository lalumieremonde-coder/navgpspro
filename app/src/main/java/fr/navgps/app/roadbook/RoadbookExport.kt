package fr.navgps.app.roadbook

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File

/** Fichier du carnet de route : copie dans Téléchargements/NavGPSPro (Android 10+) et lien de partage. */
data class ExportedFile(val name: String, val mime: String, val shareUri: Uri, val savedToDownloads: Boolean)

object RoadbookExport {
    const val PDF = "application/pdf"

    fun fileName(from: String, to: String, ext: String): String {
        fun clean(s: String) = s.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), " ").replace(Regex("\\s+"), " ").trim().take(40)
        val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.FRANCE).format(java.util.Date())
        return "Carnet de route - ${clean(from)} - ${clean(to)} - $day.$ext"
    }

    fun save(context: Context, bytes: ByteArray, name: String, mime: String): ExportedFile {
        val dir = File(context.cacheDir, "carnets").apply { mkdirs() }
        dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 7L * 86_400_000 }?.forEach { it.delete() }
        val f = File(dir, name)
        f.writeBytes(bytes)
        val shareUri = FileProvider.getUriForFile(context, context.packageName + ".files", f)
        var saved = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) runCatching {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/NavGPSPro")
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            if (uri != null) {
                context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                saved = true
            }
        }
        return ExportedFile(name, mime, shareUri, saved)
    }

    fun openIntent(f: ExportedFile): Intent = Intent.createChooser(
        Intent(Intent.ACTION_VIEW).setDataAndType(f.shareUri, f.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
        "Ouvrir le carnet de route")

    fun shareIntent(f: ExportedFile): Intent = Intent.createChooser(
        Intent(Intent.ACTION_SEND).setType(f.mime).putExtra(Intent.EXTRA_STREAM, f.shareUri)
            .putExtra(Intent.EXTRA_SUBJECT, f.name.substringBeforeLast('.'))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
        "Partager le carnet de route")
}

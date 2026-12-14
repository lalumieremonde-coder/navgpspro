package fr.navgps.app.data

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import fr.navgps.app.NavGpsApp
import java.io.File
import java.io.FileNotFoundException

/**
 * Prête les cartes installées à NavGPS Pro (et à lui seul : permission « signature », même clé de signature),
 * pour qu'il les reprenne sans les retélécharger.
 *
 *  - content://fr.navgps.app.maps/regions : une ligne par région (id, nom, region.json, fichiers « chemin|taille »)
 *  - content://fr.navgps.app.maps/file/<région>/<chemin> : lecture d'un fichier
 *  - call("delete", <région>) : supprime la région ici, une fois reprise (place libérée)
 * Le réseau routier GraphHopper (graph/) n'est pas proposé : NavGPS Pro utilise Valhalla.
 */
class MapShareProvider : ContentProvider() {
    private val app get() = context!!.applicationContext as NavGpsApp

    override fun onCreate() = true

    private fun regionDir(id: String): File? {
        if (!id.matches(Regex("[a-z0-9_-]+"))) return null
        return app.regions.installed.value.firstOrNull { it.info.id == id }?.dir
    }

    private fun busy(id: String) = app.regions.downloads.value[id] is DownloadState.Running

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
        if (uri.pathSegments.firstOrNull() != "regions") return null
        app.regions.refreshInstalled()
        val c = MatrixCursor(arrayOf("id", "name", "info", "files", "bytes", "busy"))
        for (r in app.regions.installed.value) {
            val files = r.dir.walkTopDown().filter { it.isFile }
                .map { it.relativeTo(r.dir).invariantSeparatorsPath to it.length() }
                .filter { (p, _) -> !p.startsWith("graph/") && !p.endsWith(".part") && !p.endsWith(".tmp") }
                .toList()
            val info = File(r.dir, "region.json").takeIf { it.exists() }?.readText() ?: continue
            c.addRow(arrayOf(r.info.id, r.info.name, info, files.joinToString("\n") { "${it.first}|${it.second}" },
                files.sumOf { it.second }, if (busy(r.info.id)) 1 else 0))
        }
        return c
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("Lecture seule")
        val seg = uri.pathSegments
        if (seg.size < 3 || seg[0] != "file") throw FileNotFoundException(uri.toString())
        val dir = regionDir(seg[1]) ?: throw FileNotFoundException("Région inconnue")
        val rel = seg.drop(2).joinToString("/")
        val f = File(dir, rel).canonicalFile
        if (!f.path.startsWith(dir.canonicalPath + File.separator) || rel.startsWith("graph/") || !f.isFile) throw FileNotFoundException(rel)
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method != "delete" || arg == null) return null
        val ok = regionDir(arg) != null && !busy(arg)
        if (ok) app.regions.delete(arg)
        return Bundle().apply { putBoolean("ok", ok) }
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}

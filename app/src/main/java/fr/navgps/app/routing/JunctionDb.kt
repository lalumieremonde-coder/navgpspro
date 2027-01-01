package fr.navgps.app.routing

import android.database.sqlite.SQLiteDatabase
import fr.navgps.app.core.LatLon
import java.io.File

/** Base des carrefours d'une région (junctions.db), créée pendant la préparation de la région. */
class JunctionDb private constructor(private val db: SQLiteDatabase) : JunctionLookup {

    override val dataVersion: Int = runCatching { db.version.coerceAtLeast(1) }.getOrDefault(1)

    /** Toute la base en mémoire (chargée à la première recherche ; libérée si Android manque de mémoire). */
    @Volatile private var gridCache: JunctionGrid? = null
    private val grid: JunctionGrid get() = gridCache ?: synchronized(this) { gridCache ?: loadGrid().also { gridCache = it } }

    /** Libère la copie en mémoire (elle sera relue au besoin). */
    fun trim() { gridCache = null }

    private fun loadGrid(): JunctionGrid {
        val rows = ArrayList<JunctionRec>()
        synchronized(db) {
            db.rawQuery("SELECT kind, lat, lon, bearing, value FROM junctions", null).use { c ->
                while (c.moveToNext()) rows += JunctionRec(c.getString(0), c.getDouble(1), c.getDouble(2), c.getDouble(3), c.getString(4) ?: "")
            }
        }
        return JunctionGrid(rows.asSequence(), dataVersion)
    }

    override fun near(kind: String, p: LatLon, radiusM: Double): List<JunctionRec> = grid.near(kind, p, radiusM)

    fun close() = runCatching { db.close() }

    companion object {
        /** 1 = voies et panneaux (0.5.1) ; 2 = + radars, stations, aires (0.6.0) ; 3 = + routes à péage (0.7.0) ; 4 = + services des aires (0.9.0). */
        const val VERSION = 5

        /** Version des données d'un fichier junctions.db (0 si absent). */
        fun versionOf(file: File): Int = if (!file.exists()) 0 else runCatching {
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { it.version.coerceAtLeast(1) }
        }.getOrDefault(0)

        fun open(file: File): JunctionDb? = if (!file.exists()) null else runCatching {
            JunctionDb(SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS))
        }.getOrNull()

        /** Crée la base à partir du .osm.pbf (préparation de région sur le téléphone). */
        fun build(pbf: File, out: File, progress: (Float) -> Unit): String {
            out.delete(); File(out.path + "-journal").delete()
            val db = SQLiteDatabase.openOrCreateDatabase(out, null)
            try {
                db.rawQuery("PRAGMA journal_mode=OFF", null).use { it.moveToFirst() }
                db.rawQuery("PRAGMA synchronous=OFF", null).use { it.moveToFirst() }
                db.execSQL("CREATE TABLE junctions(kind TEXT NOT NULL, lat REAL NOT NULL, lon REAL NOT NULL, bearing REAL NOT NULL, value TEXT NOT NULL)")
                val ins = db.compileStatement("INSERT INTO junctions VALUES (?,?,?,?,?)")
                db.beginTransaction()
                val b = fr.navgps.app.regionbuild.JunctionBuild(pbf) { kind, lat, lon, bearing, value ->
                    ins.bindString(1, kind); ins.bindDouble(2, lat); ins.bindDouble(3, lon); ins.bindDouble(4, bearing); ins.bindString(5, value)
                    ins.executeInsert()
                }
                b.onProgress = progress
                b.run()
                db.setTransactionSuccessful(); db.endTransaction()
                db.execSQL("CREATE INDEX idx_j ON junctions(kind, lat, lon)")
                db.execSQL("PRAGMA user_version = $VERSION")
                return b.stats
            } finally {
                if (db.inTransaction()) db.endTransaction()
                db.close()
            }
        }
    }
}

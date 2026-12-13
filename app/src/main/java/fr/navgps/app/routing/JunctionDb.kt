package fr.navgps.app.routing

import android.database.sqlite.SQLiteDatabase
import fr.navgps.app.core.LatLon
import java.io.File
import kotlin.math.cos

/** Base des carrefours d'une région (junctions.db), créée pendant la préparation de la région. */
class JunctionDb private constructor(private val db: SQLiteDatabase) : JunctionLookup {

    override val dataVersion: Int = runCatching { db.version.coerceAtLeast(1) }.getOrDefault(1)

    override fun near(kind: String, p: LatLon, radiusM: Double): List<JunctionRec> {
        val dLat = radiusM / 111_320.0
        val dLon = radiusM / (111_320.0 * cos(Math.toRadians(p.lat)).coerceAtLeast(0.2))
        val out = ArrayList<JunctionRec>()
        synchronized(db) {
            db.rawQuery(
                "SELECT lat, lon, bearing, value FROM junctions WHERE kind = ? AND lat BETWEEN ? AND ? AND lon BETWEEN ? AND ?",
                arrayOf(kind, (p.lat - dLat).toString(), (p.lat + dLat).toString(), (p.lon - dLon).toString(), (p.lon + dLon).toString()),
            ).use { c -> while (c.moveToNext()) out += JunctionRec(kind, c.getDouble(0), c.getDouble(1), c.getDouble(2), c.getString(3)) }
        }
        return out
    }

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

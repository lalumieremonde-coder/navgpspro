package fr.navgps.app.regionbuild

import com.graphhopper.GraphHopper
import fr.navgps.app.routing.GraphHopperSetup
import java.io.File

/** Construction du graphe de routage GraphHopper à partir d'un .osm.pbf, sur le téléphone. */
object GraphBuild {
    /** Profils accélérés pour un graphe construit sur le téléphone : voiture seulement (mémoire). */
    val ON_DEVICE_CH = listOf("car")

    fun build(pbf: File, outDir: File, workerThreads: Int = 2) {
        outDir.deleteRecursively()
        val cfg = GraphHopperSetup.config(outDir.absolutePath, ON_DEVICE_CH).apply {
            putObject("datareader.file", pbf.absolutePath)
            putObject("datareader.worker_threads", workerThreads)
        }
        val hopper = fr.navgps.app.routing.NavGraphHopper().init(cfg)
        try {
            hopper.importOrLoad()
        } finally {
            hopper.close()
        }
        check(File(outDir, "properties").exists()) { "Graphe incomplet" }
    }
}

package fr.navgps.app.routing

import com.valhalla.valhalla.Valhalla
import com.valhalla.valhalla.ValhallaException
import org.json.JSONObject
import java.io.File

/** Moteur Valhalla du téléphone (bibliothèque valhalla-mobile), sur un dossier de tuiles. */
class ValhallaAndroid(tilesDir: File) : ValhallaEngine {
    private val valhalla: Valhalla

    init {
        val cfgFile = File(tilesDir.parentFile, "valhalla.json")
        cfgFile.writeText(configJson(tilesDir))
        valhalla = Valhalla(cfgFile.absolutePath)
    }

    private fun <T> wrap(f: () -> T): T = try { f() } catch (e: ValhallaException) {
        val msg = e.message ?: ""
        val code = Regex("code=(-?\\d+)").find(msg)?.groupValues?.get(1)?.toIntOrNull() ?: -1
        val text = Regex("message=(.*)\\)\\s*$").find(msg)?.groupValues?.get(1) ?: msg
        throw ValhallaError(code, text)
    }

    override fun route(json: String): String = wrap { valhalla.routeRaw(json) }
    override fun traceAttributes(json: String): String = wrap { valhalla.traceAttributesRaw(json) }
    override fun matrix(json: String): String = wrap { valhalla.matrixRaw(json) }
    override fun close() = valhalla.close()

    companion object {
        /**
         * Configuration par défaut de valhalla-mobile, pointée sur le dossier de tuiles, avec des limites élargies
         * (trajets à travers la France, matrices pour choisir un passage de frontière, étapes nombreuses).
         */
        fun configJson(tilesDir: File): String {
            // Configuration par défaut livrée dans valhalla-mobile (générée par valhalla_build_config)
            val def = Valhalla::class.java.getResourceAsStream("/com/valhalla/valhalla/default.json")
                ?.use { it.readBytes().decodeToString() } ?: error("default.json absent de valhalla-mobile")
            val o = JSONObject(def)
            o.optJSONObject("mjolnir")?.apply {
                put("tile_dir", tilesDir.absolutePath)
                remove("tile_extract"); remove("traffic_extract")
            }
            o.optJSONObject("service_limits")?.let { sl ->
                sl.optJSONObject("auto")?.apply {
                    put("max_distance", 5_000_000.0); put("max_locations", 50)
                    put("max_matrix_distance", 4_000_000.0); put("max_matrix_location_pairs", 2_500)
                }
                sl.optJSONObject("pedestrian")?.apply { put("max_distance", 500_000.0); put("max_locations", 50) }
                sl.optJSONObject("trace")?.apply { put("max_shape", 100_000); put("max_distance", 5_000_000.0) }
                sl.put("max_alternates", 3)
                sl.put("max_exclude_polygons_length", 100_000)
            }
            return o.toString()
        }
    }
}

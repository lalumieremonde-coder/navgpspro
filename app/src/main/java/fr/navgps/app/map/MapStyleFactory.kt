package fr.navgps.app.map

import android.content.Context
import fr.navgps.app.data.InstalledRegion
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Construit le style MapLibre à partir du gabarit assets/style/navgps-dark.json :
 * une source PMTiles locale par région installée ; les couches sont dupliquées par région.
 */
object MapStyleFactory {
    /** Gabarits : schéma des tuiles -> (fichier de style, nom de la source dans le gabarit). */
    private val TEMPLATES = linkedMapOf(
        "openmaptiles" to ("style/navgps-%s.json" to "omt"),
        "protomaps" to ("style/navgps-%s-pm.json" to "pm"),
    )

    /** @param dark thème de carte sombre (nuit) ; par défaut, thème clair. */
    fun build(context: Context, regions: List<InstalledRegion>, buildings3d: Boolean, dark: Boolean = false): String {
        val usable = regions.filter { it.pmtiles.exists() }
        fun schemaOf(r: InstalledRegion) = if (r.info.tileSchema == "protomaps") "protomaps" else "openmaptiles"
        val parsed = TEMPLATES.mapValues { (_, v) ->
            Json.parseToJsonElement(context.assets.open(v.first.format(if (dark) "dark" else "light")).bufferedReader().use { it.readText() }).jsonObject
        }
        val root = parsed["openmaptiles"]!!

        val sources = buildJsonObject {
            usable.forEach { r ->
                put(sourceId(r), buildJsonObject {
                    put("type", "vector")
                    put("url", "pmtiles://file://${r.pmtiles.absolutePath}")
                })
                if (r.terrain.exists()) put(demId(r), buildJsonObject {
                    put("type", "raster-dem")
                    put("url", "pmtiles://file://${r.terrain.absolutePath}")
                    put("encoding", "terrarium")
                    put("tileSize", 256)
                    put("maxzoom", fr.navgps.app.regionbuild.TerrainBuild.MAX_ZOOM)
                })
            }
        }
        // Couches de fond (avant « label-first ») puis étiquettes, pour chaque gabarit et chaque région de ce schéma
        fun regionLayers(schema: String, labels: Boolean) = buildList {
            val (_, srcName) = TEMPLATES[schema]!!
            val layers = parsed[schema]!!["layers"]!!.jsonArray
            val split = layers.indexOfFirst { it.jsonObject["id"]!!.jsonPrimitive.content == "label-first" }
            val part = if (labels) layers.drop(split + 1) else layers.take(split)
            val regs = usable.filter { schemaOf(it) == schema }
            for (layer in part) {
                val obj = layer.jsonObject
                if (obj["source"]?.jsonPrimitive?.content != srcName) continue
                val id = obj["id"]!!.jsonPrimitive.content
                if (id == "building-3d" && !buildings3d) continue
                regs.forEach { r ->
                    add(JsonObject(obj.toMutableMap().apply {
                        put("id", JsonPrimitive("$id::${r.info.id}"))
                        put("source", JsonPrimitive(sourceId(r)))
                        if (id == "building-flat" && !buildings3d) remove("maxzoom")
                    }))
                }
            }
        }
        val newLayers = buildJsonArray {
            root["layers"]!!.jsonArray.first { it.jsonObject["id"]!!.jsonPrimitive.content == "background" }.let { add(it) }
            // Ombrage du relief : au-dessus des forêts et prairies, sous l'eau et les routes
            val bg = TEMPLATES.keys.flatMap { schema -> regionLayers(schema, labels = false) }
            val firstAbove = bg.indexOfFirst { l -> l.jsonObject["id"]!!.jsonPrimitive.content.let { it.startsWith("water") || it.startsWith("road") } }
                .let { if (it < 0) bg.size else it }
            bg.take(firstAbove).forEach { add(it) }
            usable.filter { it.terrain.exists() }.forEach { r ->
                add(buildJsonObject {
                    put("id", "hillshade::${r.info.id}")
                    put("type", "hillshade")
                    put("source", demId(r))
                    put("maxzoom", 16)
                    put("paint", buildJsonObject {
                        // Relief bien visible aussi la nuit : ombres franches et versants éclairés clairs
                        put("hillshade-exaggeration", if (dark) 0.6 else 0.45)
                        put("hillshade-shadow-color", if (dark) "#000000" else "#4A5A70")
                        put("hillshade-highlight-color", if (dark) "#7890C0" else "#FFFFFF")
                        put("hillshade-accent-color", if (dark) "#22355E" else "#5F7189")
                    })
                })
            }
            bg.drop(firstAbove).forEach { add(it) }
            root["layers"]!!.jsonArray.first { it.jsonObject["id"]!!.jsonPrimitive.content == "label-first" }.let { add(it) }
            TEMPLATES.keys.forEach { schema -> regionLayers(schema, labels = true).forEach { add(it) } }
        }
        val style = JsonObject(root.toMutableMap().apply {
            put("sources", sources)
            put("layers", newLayers)
        })
        return style.toString()
    }

    private fun sourceId(r: InstalledRegion) = "src-${r.info.id}"
    private fun demId(r: InstalledRegion) = "dem-${r.info.id}"
}

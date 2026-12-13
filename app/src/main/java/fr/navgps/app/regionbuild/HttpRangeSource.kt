package fr.navgps.app.regionbuild

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/** Lecture par plages d'un fichier distant (HTTP « Range »). */
class HttpRangeSource(private val http: OkHttpClient, private val url: String) : RangeSource {
    override val version: String by lazy {
        http.newCall(Request.Builder().url(url).head().build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("Carte de base inaccessible (HTTP ${r.code})")
            r.header("ETag") ?: r.header("Last-Modified") ?: ""
        }
    }

    override fun read(offset: Long, length: Long): ByteArray {
        val req = Request.Builder().url(url).header("Range", "bytes=$offset-${offset + length - 1}").build()
        http.newCall(req).execute().use { r ->
            if (r.code != 206) throw IOException("Lecture partielle refusée (HTTP ${r.code})")
            val b = r.body?.bytes() ?: throw IOException("Réponse vide")
            if (b.size.toLong() != length) throw IOException("Réponse tronquée")
            return b
        }
    }
}

object MapSources {
    /**
     * Fond de carte mondial Protomaps v4 (données OpenStreetMap, licence ODbL), hébergé gratuitement
     * par Source Cooperative (programme AWS Open Data). On n'en télécharge que la zone de la région.
     */
    const val PROTOMAPS_V4 = "https://s3.us-west-2.amazonaws.com/us-west-2.opendata.source.coop/protomaps/openstreetmap/v4.pmtiles"
    const val MAX_ZOOM = 15
}

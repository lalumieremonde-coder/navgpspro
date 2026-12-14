package fr.navgps.app.search

import java.text.Normalizer

/** Texte de recherche normalisé (minuscules, sans accents ni ponctuation). Sans dépendance Android. */
object TextNormalize {
    /** Doit correspondre à normalize() de tools/build_search_index.py */
    fun normalize(s: String): String {
        val n = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .replace("œ", "oe").replace("æ", "ae")
        return n.replace(Regex("[^a-z0-9]+"), " ").trim()
    }
}

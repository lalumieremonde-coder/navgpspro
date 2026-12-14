package fr.navgps.app.search

/**
 * Mise en forme des adresses : « 2 Rue Hermès, 31520 Ramonville-Saint-Agne, France ».
 * Les adresses BAN/OSM de l'index ont pour détail « code postal + commune ».
 */
object Addresses {
    private val POSTCODE = Regex("^(\\d{4,5}|[A-Z]{1,2}\\d[A-Z\\d]? ?\\d[A-Z]{2}|\\d{4} ?[A-Z]{2})\\s+(.+)$")

    /** Commune d'un lieu, si on peut la lire dans son détail. */
    fun cityOf(p: Place): String? = when (p.kind) {
        PlaceKind.CITY -> p.name
        PlaceKind.ADDRESS, PlaceKind.STREET -> cityOfDetail(p.detail)
        PlaceKind.POI -> p.detail.substringAfterLast(" · ", "").trim().takeIf { it.isNotEmpty() }?.let { cityOfDetail(it) ?: it }
    }

    /** « 31520 Ramonville-Saint-Agne » -> « Ramonville-Saint-Agne ». */
    fun cityOfDetail(detail: String): String? {
        val d = detail.trim()
        if (d.isEmpty()) return null
        POSTCODE.find(d)?.let { return it.groupValues[2].trim() }
        return d.takeIf { it.none(Char::isDigit) && !it.contains(" · ") }
    }

    /**
     * Adresse complète d'un lieu choisi. [nearAddress] = adresse la plus proche (pour un lieu
     * ou une ville sans numéro), [country] = pays.
     */
    fun full(p: Place, country: String?, nearAddress: String? = null): String {
        val parts = ArrayList<String>()
        when (p.kind) {
            PlaceKind.ADDRESS, PlaceKind.STREET -> { parts += p.name; if (p.detail.isNotBlank()) parts += p.detail.trim() }
            PlaceKind.CITY -> parts += p.name
            PlaceKind.POI -> {
                parts += p.name
                if (nearAddress != null) parts += nearAddress else cityOf(p)?.let { parts += it }
            }
        }
        if (!country.isNullOrBlank() && parts.none { it.contains(country) }) parts += country
        return parts.joinToString(", ")
    }
}

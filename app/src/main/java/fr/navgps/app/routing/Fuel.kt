package fr.navgps.app.routing

import kotlin.math.max

/** Énergie du véhicule ; [priceKey] = nom du carburant dans le flux officiel des prix (null : électrique). */
enum class Energy(val label: String, val unit: String, val priceKey: String?) {
    E10("SP95-E10", "L", "e10"),
    SP95("SP95", "L", "sp95"),
    SP98("SP98", "L", "sp98"),
    DIESEL("Gazole", "L", "gazole"),
    HYBRID("Hybride essence (E10)", "L", "e10"),
    GPL("GPL", "L", "gplc"),
    E85("E85 (bioéthanol)", "L", "e85"),
    ELECTRIC("Électrique", "kWh", null),
}

/** Catégorie et consommation mixte typique d'une voiture récente (2020+) : essence, gazole (L/100 km), électrique (kWh/100 km). */
enum class VehicleCategory(val label: String, val petrol: Double, val diesel: Double, val kwh: Double) {
    CITY("Citadine", 5.4, 4.4, 14.5),
    COMPACT("Compacte", 6.1, 4.9, 15.5),
    SEDAN("Berline ou break", 6.8, 5.3, 17.0),
    SUV("SUV ou 4x4", 7.4, 5.9, 19.0),
    MPV("Monospace", 7.1, 5.7, 18.0),
    VAN("Utilitaire ou camping-car", 9.5, 8.0, 26.0),
}

/** « Ma voiture » (Paramètres). [official] = consommation mixte officielle (L ou kWh / 100 km), si connue. */
data class Vehicle(
    val brand: String = "",
    val model: String = "",
    val year: Int? = null,
    val energy: Energy = Energy.E10,
    val category: VehicleCategory = VehicleCategory.COMPACT,
    val official: Double? = null,
    /** Prix saisi à la main (€/L ou €/kWh), utilisé faute de prix téléchargé. */
    val manualPrice: Double? = null,
) {
    val name: String get() = listOf(brand, model).filter { it.isNotBlank() }.joinToString(" ") +
        (year?.let { " ($it)" } ?: "")

    /** Consommation mixte retenue (officielle, sinon estimée d'après la catégorie, l'énergie et l'année). */
    val mixed: Double get() = official ?: estimatedMixed()
    val isEstimated: Boolean get() = official == null

    fun estimatedMixed(): Double {
        val base = when (energy) {
            Energy.DIESEL -> category.diesel
            Energy.ELECTRIC -> category.kwh
            Energy.HYBRID -> category.petrol * 0.75
            Energy.GPL -> category.petrol * 1.25   // en litres de GPL
            Energy.E85 -> category.petrol * 1.30   // en litres d'E85
            else -> category.petrol
        }
        // Les voitures plus anciennes consomment davantage (environ 1 % par an avant 2020, au plus +35 %)
        val y = year ?: 2020
        val age = (2020 - y).coerceIn(0, 35)
        return base * (1 + 0.01 * age)
    }

    /** Enregistrement simple « clé=valeur » séparé par des « | » (lisible sans bibliothèque JSON). */
    fun encode(): String = listOf(
        "brand=" + brand.replace("|", " "), "model=" + model.replace("|", " "), "year=" + (year ?: ""),
        "energy=" + energy.name, "category=" + category.name, "official=" + (official ?: ""), "price=" + (manualPrice ?: ""),
    ).joinToString("|")

    companion object {
        fun decode(s: String?): Vehicle? {
            if (s.isNullOrBlank()) return null
            val m = s.split('|').mapNotNull { kv -> kv.indexOf('=').takeIf { it > 0 }?.let { kv.substring(0, it) to kv.substring(it + 1) } }.toMap()
            return Vehicle(
                brand = m["brand"].orEmpty(), model = m["model"].orEmpty(), year = m["year"]?.toIntOrNull(),
                energy = m["energy"]?.let { runCatching { Energy.valueOf(it) }.getOrNull() } ?: Energy.E10,
                category = m["category"]?.let { runCatching { VehicleCategory.valueOf(it) }.getOrNull() } ?: VehicleCategory.COMPACT,
                official = m["official"]?.replace(',', '.')?.toDoubleOrNull(),
                manualPrice = m["price"]?.replace(',', '.')?.toDoubleOrNull(),
            )
        }
    }
}

/** Consommation estimée d'un trajet, par type de route. */
data class FuelUse(val amount: Double, val unit: String, val byType: List<Pair<String, Double>>, val estimated: Boolean) {
    fun cost(pricePerUnit: Double?): Double? = pricePerUnit?.let { amount * it }
}

/**
 * Consommation selon la vitesse : en ville, les arrêts et redémarrages coûtent cher ;
 * vers 60-80 km/h la consommation est la plus basse ; au-delà, la résistance de l'air
 * (qui croît avec le carré de la vitesse) domine : 130 km/h consomme bien plus que 110.
 * La courbe est calée pour que le cycle mixte officiel redonne la consommation mixte,
 * puis majorée de 10 % (écart habituel entre l'homologation et la conduite réelle).
 */
object FuelModel {
    private const val REAL_WORLD = 1.10

    /** Forme de la courbe (sans unité) à [v] km/h. */
    fun shape(energy: Energy, v: Double): Double {
        val s = max(v, 8.0)
        return when (energy) {
            // Électrique et hybride récupèrent l'énergie au freinage : la ville pèse peu
            Energy.ELECTRIC -> 9.0 + 45.0 / s + 0.00085 * s * s
            Energy.HYBRID -> 2.4 + 55.0 / s + 0.00030 * s * s
            else -> 2.6 + 120.0 / s + 0.00028 * s * s
        }
    }

    /** Cycle mixte de référence (proche du WLTP) : ville, route, voie rapide, autoroute. */
    private fun reference(energy: Energy): Double =
        0.30 * shape(energy, 25.0) + 0.30 * shape(energy, 55.0) + 0.22 * shape(energy, 85.0) + 0.18 * shape(energy, 115.0)

    /** Consommation pour 100 km à la vitesse moyenne [v]. */
    fun per100(vehicle: Vehicle, v: Double): Double =
        vehicle.mixed * shape(vehicle.energy, v) / reference(vehicle.energy) * REAL_WORLD

    private fun type(roadClass: String?, v: Double): String = when {
        roadClass == "motorway" -> "Autoroute"
        roadClass == "trunk" || (v >= 85 && roadClass == "primary") -> "Voie rapide"
        v < 45 || roadClass in setOf("residential", "living_street", "service") -> "Ville"
        else -> "Route"
    }

    private fun group(rc: String?): String = when (rc) {
        "motorway" -> "A"; "trunk", "primary" -> "N"; "secondary", "tertiary", "unclassified" -> "D"; else -> "V"
    }

    fun estimate(route: Route, vehicle: Vehicle): FuelUse {
        val c = route.cumulative
        val by = LinkedHashMap<String, Double>()
        var total = 0.0
        fun add(meters: Double, millis: Long, rc: String?) {
            if (meters <= 0) return
            // Vitesse moyenne du morceau, bornée à des valeurs plausibles (un morceau très court peut donner n'importe quoi)
            val v = (if (millis > 0) meters / (millis / 1000.0) * 3.6 else 50.0).coerceIn(20.0, 130.0)
            // En ville, feux et priorités : un peu plus qu'à vitesse constante
            val eff = if (v < 45) v * 0.85 else v
            val amount = per100(vehicle, eff) * meters / 100_000.0
            total += amount
            val t = type(rc, v)
            by[t] = (by[t] ?: 0.0) + amount
        }
        if (route.times.isNotEmpty() && c.isNotEmpty()) {
            // Les tronçons de Valhalla sont très courts (quelques dizaines de mètres) : on les regroupe en morceaux
            // d'au moins 2 km du même type de route avant de calculer la vitesse. Calculée tronçon par tronçon,
            // la vitesse était parfois absurde (5 km/h) et la consommation, très sensible aux basses vitesses, explosait.
            var accM = 0.0; var accMs = 0L; var accRc: String? = null
            fun flush() { if (accM > 0) add(accM, accMs, accRc); accM = 0.0; accMs = 0L }
            for (t in route.times) {
                val f = t.first.coerceIn(0, c.size - 1); val l = t.last.coerceIn(0, c.size - 1)
                val rc = route.spanAt(route.roadClasses, f)?.value
                if (accM > 0 && group(rc) != group(accRc) && accM >= 300) flush()
                if (accM == 0.0) accRc = rc
                accM += c[l] - c[f]; accMs += t.value.toLongOrNull() ?: 0L
                if (accM >= 2_000) flush()
            }
            flush()
        } else add(route.distanceMeters, route.durationMillis, null)
        val order = listOf("Ville", "Route", "Voie rapide", "Autoroute")
        return FuelUse(total, vehicle.energy.unit, order.mapNotNull { k -> by[k]?.let { k to it } }, vehicle.isEstimated)
    }
}

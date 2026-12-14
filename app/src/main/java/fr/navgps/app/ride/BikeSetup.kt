package fr.navgps.app.ride

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Taille de roue : diamètre de la jante au talon (ETRTO, mm) et nom courant. */
enum class WheelSize(val beadMm: Int, val label: String) {
    W20(406, "20 pouces (pliant, enfant)"),
    W24(507, "24 pouces"),
    W26(559, "26 pouces (VTT ancien, randonnée)"),
    W650B(584, "27,5 pouces / 650B"),
    W700C(622, "28 pouces / 700C (route, VTC, ville)"),
    W29(622, "29 pouces (VTT)"),
}

/** Pneus : résistance au roulement de référence (Crr) pour un pneu de largeur moyenne, bien gonflé, sur bon asphalte. */
enum class TireType(val crr: Double, val label: String) {
    ROAD(0.0040, "Route lisse"),
    TOURING(0.0055, "Randonnée / VTC (peu de crampons)"),
    CITY(0.0065, "Ville (renforcé anti-crevaison)"),
    GRAVEL(0.0070, "Gravel / chemin"),
    MTB(0.0100, "VTT à crampons"),
}

/** Position sur le vélo : surface frontale × coefficient de traînée (CdA, m²). */
enum class RidingPosition(val cda: Double, val label: String) {
    UPRIGHT(0.60, "Droite (vélo de ville, hollandais)"),
    RELAXED(0.48, "Détendue (VTC, VTT, mains en haut)"),
    HOODS(0.38, "Route, mains sur les cocottes"),
    DROPS(0.32, "Route, mains en bas du cintre"),
    AERO(0.25, "Aéro (prolongateurs, contre-la-montre)"),
}

/**
 * Le cycliste et son vélo, pour le calcul de la puissance et des calories.
 * Les masses des roues comptent deux fois en accélération (inertie de rotation).
 */
@Serializable
data class BikeSetup(
    val riderKg: Double = 75.0,
    val bikeKg: Double = 13.0,
    /** Bagages, sacoches, eau… */
    val luggageKg: Double = 1.5,
    val wheel: WheelSize = WheelSize.W700C,
    /** Largeur des pneus (mm). */
    val tireWidthMm: Int = 35,
    val tire: TireType = TireType.TOURING,
    /** Pression de gonflage (bar), 0 = recommandée par le fabricant. */
    val pressureBar: Double = 0.0,
    val position: RidingPosition = RidingPosition.RELAXED,
    /** Masse des deux roues complètes (kg) : inertie de rotation. */
    val wheelsKg: Double = 3.0,
    /** Rendement de la transmission (chaîne propre et huilée ≈ 0,97). */
    val drivetrain: Double = 0.97,
    /** Assistance électrique : part de la puissance fournie par le moteur (0 = vélo musculaire). */
    val assistPercent: Int = 0,
) {
    val totalKg: Double get() = riderKg + bikeKg + luggageKg

    /**
     * Résistance au roulement : valeur du pneu, corrigée par la taille de roue (une grande roue roule mieux,
     * en racine du diamètre), la largeur (pneu large un peu meilleur à pression adaptée) et la pression.
     */
    val crr: Double get() {
        val diameter = wheel.beadMm + 2.0 * tireWidthMm
        val sizeF = kotlin.math.sqrt(672.0 / diameter)          // 700×25 comme référence
        val widthF = when {
            tireWidthMm <= 23 -> 1.05
            tireWidthMm <= 32 -> 1.0
            tireWidthMm <= 45 -> 0.97
            else -> 1.0                                          // gros pneus : plus de matière à déformer
        }
        val ref = recommendedBar()
        val pressF = if (pressureBar <= 0.0) 1.0 else kotlin.math.sqrt(ref / pressureBar.coerceIn(0.8, 12.0)).coerceIn(0.85, 1.5)
        return tire.crr * sizeF * widthF * pressF
    }

    /** Pression courante pour cette largeur de pneu et ce poids (bar). */
    fun recommendedBar(): Double {
        val base = when {
            tireWidthMm <= 25 -> 7.0
            tireWidthMm <= 28 -> 6.0
            tireWidthMm <= 32 -> 5.0
            tireWidthMm <= 40 -> 4.0
            tireWidthMm <= 50 -> 3.0
            else -> 2.0
        }
        return base * (totalKg / 85.0).coerceIn(0.8, 1.25)
    }

    /** Masse équivalente en accélération : masse totale + inertie des roues (cerceau : I/r² ≈ m). */
    val inertialKg: Double get() = totalKg + wheelsKg * 0.9

    fun encode(): String = JSON.encodeToString(serializer(), this)

    companion object {
        private val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        fun decode(s: String?): BikeSetup = s?.let { runCatching { JSON.decodeFromString(serializer(), it) }.getOrNull() } ?: BikeSetup()
    }
}

/** Vent saisi par l'utilisateur : vitesse (km/h) et direction D'OÙ il vient (degrés, 0 = nord, 90 = est). */
@Serializable
data class Wind(val speedKmh: Double = 0.0, val fromDeg: Double = 0.0) {
    /** Composante de face (m/s, négative = vent arrière) pour un cap [bearingDeg]. */
    fun headwind(bearingDeg: Double): Double =
        speedKmh / 3.6 * kotlin.math.cos(Math.toRadians(bearingDeg - fromDeg))

    companion object {
        val DIRECTIONS = listOf("Nord" to 0.0, "Nord-Est" to 45.0, "Est" to 90.0, "Sud-Est" to 135.0,
            "Sud" to 180.0, "Sud-Ouest" to 225.0, "Ouest" to 270.0, "Nord-Ouest" to 315.0)
        fun name(deg: Double): String = DIRECTIONS.minBy { kotlin.math.abs(((it.second - deg + 540) % 360) - 180) }.first
    }
}

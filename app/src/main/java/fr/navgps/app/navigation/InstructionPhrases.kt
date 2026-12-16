package fr.navgps.app.navigation

import fr.navgps.app.routing.Maneuver
import fr.navgps.app.routing.ManeuverType
import fr.navgps.app.routing.Route
import fr.navgps.app.routing.TravelMode
import kotlin.math.roundToInt

/** Formulation naturelle des consignes vocales en français. */
class InstructionPhrases {

    /**
     * Annonce de départ : « C'est parti vers Ramonville-Saint-Agne. Trajet de 123 kilomètres,
     * environ 1 heure 17, arrivée prévue vers 11 h 35. » puis la première consigne.
     */
    fun start(route: Route, next: Maneuver?, dist: Double, destination: String = "", nowMillis: Long = System.currentTimeMillis()): String {
        val total = Format.distanceSpoken(route.distanceMeters)
        val duration = Format.durationSpoken(route.durationMillis)
        val dest = destination.trim().takeIf { it.isNotEmpty() }?.let { " vers ${SpeechText.expandAbbreviations(it)}" } ?: ""
        val eta = Format.clockSpoken(nowMillis + route.durationMillis)
        val stops = if (route.pauseMillis > 0) ", dont ${Format.durationSpoken(route.pauseMillis)} d'arrêts" else ""
        val base = "C'est parti$dest. Trajet de $total, environ $duration$stops, arrivée prévue vers $eta."
        val first = next?.let { " ${capitalize(inDistance(it, dist))}" } ?: ""
        return base + first
    }

    fun arrived() = "Vous êtes arrivé à destination."

    fun rerouting(mode: TravelMode) =
        if (mode == TravelMode.CAR) "Recalcul de l'itinéraire." else "Nouvel itinéraire."

    /**
     * « Dans 300 mètres, au feu, tournez à droite sur la rue X. » ; avec [then] (manœuvre toute proche) :
     * « …, puis aussitôt après, prenez la sortie à gauche, direction Ramonville. »
     */
    fun inDistance(m: Maneuver, dist: Double, withLanes: Boolean = false, then: Maneuver? = null, landmark: String? = null, laneSide: String? = null): String {
        if (m.type == ManeuverType.ARRIVE) return "Dans ${Format.distanceSpoken(dist)}, vous serez arrivé."
        val lanes = if (withLanes) m.lanes?.let { fr.navgps.app.routing.LaneLogic.phrase(it) }?.let { " ${capitalize(it)}." }
            ?: laneSide?.let { " Placez-vous sur la voie de $it." } ?: "" else ""
        val lm = landmark?.let { "$it, " } ?: ""
        val chained = then?.takeIf { it.type != ManeuverType.ARRIVE }
        // Deux manœuvres enchaînées : la direction utile est celle de la seconde, on ne la dit qu'une fois
        val first = "Dans ${Format.distanceSpoken(dist)}, $lm${action(m, withDirection = chained?.destination.isNullOrBlank())}"
        val next = chained?.let { " Puis aussitôt après, ${action(it)}" } ?: ""
        return first + lanes + next
    }

    /** « direction A 61, Toulouse » à partir du panneau (« A61 · Toulouse »). */
    private fun direction(m: Maneuver): String {
        val d = m.destination?.trim()?.takeIf { it.isNotEmpty() } ?: return ""
        return ", direction " + SpeechText.expandAbbreviations(d.replace(" · ", ", "))
    }

    /** Longue portion sans manœuvre : « Restez sur cette route pendant 56 km. Puis, dans environ 45 minutes, … » */
    fun longStretch(currentStreet: String, m: Maneuver, dist: Double, millis: Long): String {
        val road = currentStreet.trim().takeIf { it.isNotEmpty() }?.let { "sur ${articleFor(it)}${SpeechText.expandAbbreviations(it)}" } ?: "sur cette route"
        val then = if (m.type == ManeuverType.ARRIVE) "vous serez arrivé." else action(m)
        return "Restez $road pendant ${Format.distanceSpoken(dist)}. Puis, dans environ ${Format.durationSpoken(millis)}, $then"
    }

    fun now(m: Maneuver, then: Maneuver?, landmark: String? = null): String {
        if (m.type == ManeuverType.ARRIVE) return "Votre destination est droit devant."
        val chained = then != null && then.type != ManeuverType.ARRIVE
        val first = capitalize((landmark?.let { "$it, " } ?: "") + action(m, withDirection = !chained || then?.destination.isNullOrBlank()))
        return if (chained) "${first.removeSuffix(".")}, puis ${action(then)}" else first
    }

    private fun action(m: Maneuver, withDirection: Boolean = true): String {
        val dir = if (withDirection) direction(m) else ""
        val st = streetSuffix(m.streetName)
        val street = if (dir.isNotEmpty() && st != ".") "$dir,$st" else dir + st
        return when (m.type) {
            ManeuverType.DEPART, ManeuverType.CONTINUE -> "continuez tout droit$street"
            ManeuverType.SLIGHT_LEFT -> "tournez légèrement à gauche$street"
            ManeuverType.LEFT -> "tournez à gauche$street"
            ManeuverType.SHARP_LEFT -> "tournez franchement à gauche$street"
            ManeuverType.SLIGHT_RIGHT -> "tournez légèrement à droite$street"
            ManeuverType.RIGHT -> "tournez à droite$street"
            ManeuverType.SHARP_RIGHT -> "tournez franchement à droite$street"
            ManeuverType.KEEP_LEFT -> "restez sur la gauche$street"
            ManeuverType.KEEP_RIGHT -> "restez sur la droite$street"
            ManeuverType.EXIT_LEFT, ManeuverType.EXIT_RIGHT -> {
                val n = m.exitRef?.trim()?.takeIf { it.isNotEmpty() }?.let { " numéro $it" } ?: ""
                "prenez la sortie$n${if (m.type == ManeuverType.EXIT_LEFT) " à gauche" else ""}$street"
            }
            ManeuverType.UTURN -> "faites demi-tour dès que possible"
            ManeuverType.ROUNDABOUT ->
                if (m.exitNumber > 0) "au rond-point, prenez la ${ordinal(m.exitNumber)} sortie${roundaboutSide(m.turnAngle).let { if (it.isNotEmpty() && street != ".") "$it," else it }}$street"
                else "prenez le rond-point$street"
            ManeuverType.LEAVE_ROUNDABOUT -> "quittez le rond-point$street"
            ManeuverType.VIA -> "vous atteignez votre étape"
            ManeuverType.ARRIVE -> "vous êtes arrivé"
        }
    }

    /** Sens réel de la sortie du rond-point : « en face », « à droite », « à gauche ». */
    private fun roundaboutSide(angle: Int?): String = when {
        angle == null -> ""
        angle in -45..45 -> ", en face"
        angle > 150 || angle < -150 -> ", pour faire demi-tour"
        angle > 0 -> ", à droite"
        else -> ", à gauche"
    }

    private fun streetSuffix(name: String): String {
        val n = SpeechText.expandAbbreviations(name.trim())
        if (n.isEmpty()) return "."
        return " sur ${articleFor(n)}$n."
    }

    /** « sur la rue X », « sur l'avenue Y », « sur le boulevard Z », « sur la D 906 »… */
    private fun articleFor(name: String): String {
        val lower = name.lowercase()
        val hasArticle = listOf("la ", "le ", "les ", "l'", "l’").any { lower.startsWith(it) }
        if (hasArticle) return ""
        val first = lower.substringBefore(' ')
        val feminine = setOf("rue", "route", "avenue", "allée", "place", "impasse", "voie", "rocade",
            "autoroute", "nationale", "départementale", "promenade", "chaussée", "esplanade", "cour", "traverse")
        val masculine = setOf("boulevard", "chemin", "quai", "cours", "pont", "passage", "square", "sentier",
            "rond-point", "faubourg", "carrefour", "périphérique", "tunnel", "parvis", "mail")
        return when {
            first.firstOrNull()?.let { it in "aeéèêiîoôuh" } == true && first in feminine + masculine -> "l'"
            first in feminine -> "la "
            first in masculine -> "le "
            Regex("^[adn]\\s?\\d+").containsMatchIn(lower) -> "la "
            else -> ""
        }
    }

    private fun ordinal(n: Int) = when (n) {
        1 -> "première"; 2 -> "deuxième"; 3 -> "troisième"; 4 -> "quatrième"
        5 -> "cinquième"; 6 -> "sixième"; else -> "${n}e"
    }

    private fun capitalize(s: String) = s.replaceFirstChar { it.uppercase() }
}

object SpeechText {
    private val units = listOf(
        // « 8h30 », « 8 h 30 », « 14h » -> heures
        Regex("\\b(\\d{1,2}) ?h ?(\\d{2})\\b") to { m: MatchResult -> hourWords(m.groupValues[1]) + " " + m.groupValues[2].trimStart('0').ifEmpty { "" } },
        Regex("\\b(\\d{1,2}) ?h\\b") to { m: MatchResult -> hourWords(m.groupValues[1]) },
        Regex("(\\d) ?km/h\\b") to { m: MatchResult -> "${m.groupValues[1]} kilomètres heure" },
        Regex("(\\d) ?km\\b") to { m: MatchResult -> "${m.groupValues[1]} kilomètres" },
        Regex("(\\d) ?kW\\b") to { m: MatchResult -> "${m.groupValues[1]} kilowatts" },
        Regex("(\\d) ?min\\b") to { m: MatchResult -> "${m.groupValues[1]} minutes" },
        Regex("(\\d) ?m\\b") to { m: MatchResult -> "${m.groupValues[1]} mètres" },
        Regex("(\\d) ?€") to { m: MatchResult -> "${m.groupValues[1]} euros" },
        Regex("(\\d) ?%") to { m: MatchResult -> "${m.groupValues[1]} pour cent" },
        Regex("\\bN° ?") to { _: MatchResult -> "numéro " },
    )

    private fun hourWords(h: String): String {
        val n = h.toIntOrNull() ?: return "$h heures"
        return if (n == 0) "minuit" else "$n heure${if (n > 1) "s" else ""}"
    }

    /** Texte prêt à être lu : unités et abréviations en toutes lettres (« 8 h 30 » -> « 8 heures 30 », « 5 km » -> « 5 kilomètres »). */
    fun forSpeech(text: String): String {
        var r = text
        for ((re, f) in units) r = re.replace(r) { f(it) }
        return r.replace(Regex(" {2,}"), " ").replace(" .", ".").replace(" ,", ",")
    }

    private val abbreviations = listOf(
        "Av." to "Avenue", "Bd" to "Boulevard", "Bld" to "Boulevard", "Ch." to "Chemin",
        "Pl." to "Place", "Rte" to "Route", "St " to "Saint ", "Ste " to "Sainte ", "Imp." to "Impasse",
        "Fg" to "Faubourg", "Gal " to "Général ", "Mal " to "Maréchal ", "Dr " to "Docteur ",
    )

    fun expandAbbreviations(s: String): String {
        var r = s
        for ((a, b) in abbreviations) {
            if (r.startsWith(a)) r = b + r.removePrefix(a)
            r = r.replace(" $a", " $b")
        }
        // « A 6 » -> « A6 » prononcé correctement ; « D906 » -> « D 906 »
        r = r.replace(Regex("\\b([ADN])\\s?(\\d+)")) { "${it.groupValues[1]} ${it.groupValues[2]}" }
        return r
    }
}

object Format {
    fun distanceSpoken(m: Double): String = when {
        m < 30 -> "quelques mètres"
        m < 975 -> "${roundTo(m, if (m < 200) 10 else 50)} mètres"
        m < 10_000 -> {
            val km = (m / 100).roundToInt() / 10.0
            if (km % 1.0 == 0.0) "${km.toInt()} kilomètre${if (km >= 2) "s" else ""}"
            else "${km.toString().replace('.', ',')} kilomètres"
        }
        else -> "${(m / 1000).roundToInt()} kilomètres"
    }

    fun distanceShort(m: Double): String = when {
        m < 1000 -> "${roundTo(m, if (m < 100) 5 else 10)} m"
        m < 10_000 -> String.format(java.util.Locale.FRANCE, "%.1f km", m / 1000)
        else -> "${(m / 1000).roundToInt()} km"
    }

    fun durationSpoken(ms: Long): String {
        val min = (ms / 60_000.0).roundToInt().coerceAtLeast(1)
        val h = min / 60
        val mm = min % 60
        return when {
            h == 0 -> "$min minute${if (min > 1) "s" else ""}"
            mm == 0 -> "$h heure${if (h > 1) "s" else ""}"
            else -> "$h heure${if (h > 1) "s" else ""} $mm"
        }
    }

    /** Heure parlée : « 11 h 35 », « 9 heures ». */
    fun clockSpoken(epochMillis: Long): String {
        val c = java.util.Calendar.getInstance().apply { timeInMillis = epochMillis }
        val h = c.get(java.util.Calendar.HOUR_OF_DAY)
        val m = c.get(java.util.Calendar.MINUTE)
        // Toujours en toutes lettres : la voix lisait « 8 h 30 » comme « 8 H 30 »
        val hours = if (h == 0) "minuit" else "$h heure${if (h > 1) "s" else ""}"
        return if (m == 0) hours else "$hours $m"
    }

    fun durationShort(ms: Long): String {
        val min = (ms / 60_000.0).roundToInt().coerceAtLeast(1)
        return if (min < 60) "$min min" else "${min / 60} h ${"%02d".format(min % 60)}"
    }

    private fun roundTo(v: Double, step: Int) = ((v / step).roundToInt() * step).coerceAtLeast(step)
}

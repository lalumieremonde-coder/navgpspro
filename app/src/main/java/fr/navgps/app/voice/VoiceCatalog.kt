package fr.navgps.app.voice

/**
 * Voix neuronales Piper françaises, converties pour sherpa-onnx (licences libres).
 * Archives : https://github.com/k2-fsa/sherpa-onnx/releases/tag/tts-models
 */
data class VoiceInfo(
    val id: String,
    val displayName: String,
    val description: String,
    val archive: String,
    val speakerId: Int = 0,
    val approxSizeMb: Int,
    /** Moteur : « vits » (Piper) ou « supertonic » (Supertonic 3, multilingue, 10 voix expressives). */
    val engine: String = "vits",
    /** Voix féminine (pour le moteur de synthèse d'Android). */
    val female: Boolean = false,
) {
    val url get() = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/$archive.tar.bz2"
}

object VoiceCatalog {
    const val ANDROID_TTS = "android"
    /** Voix Android choisie par son nom : « android:fr-fr-x-frd-local ». */
    const val ANDROID_PREFIX = "android:"

    const val SUPERTONIC_ARCHIVE = "sherpa-onnx-supertonic-3-tts-int8-2026-05-11"
    /** Les 10 voix de Supertonic 3 (5 féminines puis 5 masculines), très expressives. */
    private val SUPERTONIC = listOf(
        "Camille" to "Voix féminine expressive, naturelle",
        "Léa" to "Voix féminine expressive, claire et aiguë",
        "Manon" to "Voix féminine expressive, douce",
        "Chloé" to "Voix féminine expressive, dynamique",
        "Inès" to "Voix féminine expressive, posée",
        "Hugo" to "Voix masculine expressive, médium",
        "Louis" to "Voix masculine expressive, grave",
        "Gabriel" to "Voix masculine expressive, chaleureuse",
        "Arthur" to "Voix masculine expressive, claire",
        "Jules" to "Voix masculine expressive, profonde",
    )

    val voices = listOf(
        VoiceInfo("siwis", "Siwis", "Voix féminine claire et naturelle (recommandée)", "vits-piper-fr_FR-siwis-medium", 0, 64, female = true),
        VoiceInfo("tom", "Tom", "Voix masculine posée", "vits-piper-fr_FR-tom-medium", 0, 64),
        VoiceInfo("upmc-jessica", "Jessica", "Voix féminine expressive (UPMC)", "vits-piper-fr_FR-upmc-medium", 0, 76, female = true),
        VoiceInfo("upmc-pierre", "Pierre", "Voix masculine expressive (UPMC)", "vits-piper-fr_FR-upmc-medium", 1, 76),
        VoiceInfo("gilles", "Gilles", "Voix masculine légère (qualité basse, rapide)", "vits-piper-fr_FR-gilles-low", 0, 28),
        // Nouvelles voix Piper (1.7.0)
        VoiceInfo("miro", "Miro", "Voix masculine, haute qualité", "vits-piper-fr_FR-miro-high", 0, 67),
        VoiceInfo("tjiho", "Tjiho", "Voix masculine chaleureuse", "vits-piper-fr_FR-tjiho-model1", 0, 67),
    ) + SUPERTONIC.mapIndexed { i, (name, desc) ->
        // Supertonic 3 : un seul téléchargement (129 Mo) pour les 10 voix
        VoiceInfo("st-$i", name, desc, SUPERTONIC_ARCHIVE, i, 129, engine = "supertonic", female = i < 5)
    }

    fun byId(id: String) = voices.firstOrNull { it.id == id }
}

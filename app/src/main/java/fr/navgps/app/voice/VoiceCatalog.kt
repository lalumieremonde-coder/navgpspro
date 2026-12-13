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
) {
    val url get() = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/$archive.tar.bz2"
}

object VoiceCatalog {
    const val ANDROID_TTS = "android"

    val voices = listOf(
        VoiceInfo("siwis", "Siwis", "Voix féminine claire et naturelle (recommandée)", "vits-piper-fr_FR-siwis-medium", 0, 64),
        VoiceInfo("tom", "Tom", "Voix masculine posée", "vits-piper-fr_FR-tom-medium", 0, 64),
        VoiceInfo("upmc-jessica", "Jessica", "Voix féminine expressive (UPMC)", "vits-piper-fr_FR-upmc-medium", 0, 76),
        VoiceInfo("upmc-pierre", "Pierre", "Voix masculine expressive (UPMC)", "vits-piper-fr_FR-upmc-medium", 1, 76),
        VoiceInfo("gilles", "Gilles", "Voix masculine légère (qualité basse, rapide)", "vits-piper-fr_FR-gilles-low", 0, 28),
    )

    fun byId(id: String) = voices.firstOrNull { it.id == id }
}

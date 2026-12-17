package fr.navgps.app.voice

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.speech.tts.TextToSpeech

/** Réponses aux demandes du système (données vocales, texte d'exemple) pour le moteur NavGPS Pro. */
class TtsDataActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val result = Intent()
        when (intent?.action) {
            TextToSpeech.Engine.ACTION_CHECK_TTS_DATA -> {
                result.putStringArrayListExtra(TextToSpeech.Engine.EXTRA_AVAILABLE_VOICES, arrayListOf("fra-FRA"))
                result.putStringArrayListExtra(TextToSpeech.Engine.EXTRA_UNAVAILABLE_VOICES, arrayListOf())
                setResult(TextToSpeech.Engine.CHECK_VOICE_DATA_PASS, result)
            }
            TextToSpeech.Engine.ACTION_GET_SAMPLE_TEXT -> {
                result.putExtra("sampleText", "Bonjour, je suis une voix de NavGPS Pro.")
                setResult(TextToSpeech.LANG_AVAILABLE, result)
            }
            else -> setResult(RESULT_CANCELED)
        }
        finish()
    }
}

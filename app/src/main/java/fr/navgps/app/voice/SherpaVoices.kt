package fr.navgps.app.voice

import com.k2fsa.sherpa.onnx.GeneratedAudio
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.File

/** Création des moteurs sherpa-onnx et synthèse, communes au guidage et au moteur de synthèse d'Android. */
object SherpaVoices {
    fun create(info: VoiceInfo, dir: File): OfflineTts {
        val model = when (info.engine) {
            "supertonic" -> {
                fun f(name: String) = File(dir, name).also { require(it.exists()) { "$name introuvable" } }.absolutePath
                OfflineTtsModelConfig(
                    supertonic = OfflineTtsSupertonicModelConfig(
                        durationPredictor = f("duration_predictor.int8.onnx"),
                        textEncoder = f("text_encoder.int8.onnx"),
                        vectorEstimator = f("vector_estimator.int8.onnx"),
                        vocoder = f("vocoder.int8.onnx"),
                        ttsJson = f("tts.json"),
                        unicodeIndexer = f("unicode_indexer.bin"),
                        voiceStyle = f("voice.bin"),
                    ),
                    numThreads = 2, debug = false, provider = "cpu",
                )
            }
            else -> {
                val onnx = dir.listFiles()?.firstOrNull { it.name.endsWith(".onnx") } ?: error("modèle .onnx introuvable")
                OfflineTtsModelConfig(
                    vits = OfflineTtsVitsModelConfig(
                        model = onnx.absolutePath,
                        tokens = File(dir, "tokens.txt").absolutePath,
                        dataDir = File(dir, "espeak-ng-data").absolutePath,
                        noiseScale = 0.667f, noiseScaleW = 0.8f, lengthScale = 1.0f,
                    ),
                    numThreads = 2, debug = false, provider = "cpu",
                )
            }
        }
        return OfflineTts(assetManager = null, config = OfflineTtsConfig(model = model, maxNumSentences = 1))
    }

    fun generate(tts: OfflineTts, info: VoiceInfo, text: String, speed: Float): GeneratedAudio =
        if (info.engine == "supertonic")
            tts.generateWithConfig(text, GenerationConfig(0.2f, speed, info.speakerId, FloatArray(0), 0, "", 5, mapOf("lang" to "fr")))
        else tts.generate(text = text, sid = info.speakerId, speed = speed)
}

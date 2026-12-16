package fr.navgps.app.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.speech.tts.TextToSpeech
import android.util.Log
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * Guidage vocal : voix neuronale Piper (sherpa-onnx, hors ligne) avec repli
 * automatique sur le moteur de synthèse Android.
 */
class VoiceGuide(private val context: Context, private val voiceStore: VoiceStore) {

    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "voice").apply { priority = Thread.MAX_PRIORITY } }
    private val generation = AtomicLong(0)
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private var piper: OfflineTts? = null
    private var piperVoiceId: String? = null
    private var speakerId = 0
    private var androidTts: TextToSpeech? = null
    private var androidReady = false
    private var currentTrack: AudioTrack? = null

    @Volatile var enabled = true
    @Volatile var speed = 1.0f
    @Volatile var volume = 1.0f

    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attributes)
        .build()

    /** Sélectionne la voix (id du catalogue ou VoiceCatalog.ANDROID_TTS). */
    fun selectVoice(voiceId: String) {
        executor.execute { loadVoice(voiceId) }
    }

    private fun loadVoice(voiceId: String) {
        if (voiceId == piperVoiceId && piper != null) return
        piper?.release()
        piper = null
        piperVoiceId = null
        val info = VoiceCatalog.byId(voiceId)
        val dir = info?.let { voiceStore.installedDir(it) }
        if (info != null && dir != null) {
            try {
                val model = dir.listFiles()?.firstOrNull { it.name.endsWith(".onnx") }
                    ?: error("modèle .onnx introuvable")
                val config = OfflineTtsConfig(
                    model = OfflineTtsModelConfig(
                        vits = OfflineTtsVitsModelConfig(
                            model = model.absolutePath,
                            tokens = File(dir, "tokens.txt").absolutePath,
                            dataDir = File(dir, "espeak-ng-data").absolutePath,
                            noiseScale = 0.667f,
                            noiseScaleW = 0.8f,
                            lengthScale = 1.0f,
                        ),
                        numThreads = 2,
                        debug = false,
                        provider = "cpu",
                    ),
                    maxNumSentences = 1,
                )
                piper = OfflineTts(assetManager = null, config = config)
                piperVoiceId = voiceId
                speakerId = info.speakerId
                return
            } catch (t: Throwable) {
                Log.w(TAG, "Voix Piper indisponible, repli sur la synthèse Android", t)
            }
        }
        ensureAndroidTts()
    }

    private fun ensureAndroidTts() {
        if (androidTts != null) return
        androidTts = TextToSpeech(context) { status ->
            androidReady = status == TextToSpeech.SUCCESS
            if (androidReady) {
                androidTts?.language = Locale.FRANCE
                androidTts?.setAudioAttributes(attributes)
            }
        }
    }

    /**
     * Prononce [text]. Une annonce urgente interrompt l'annonce en cours ;
     * sinon elle est mise en file d'attente.
     */
    fun speak(text0: String, urgent: Boolean = false) {
        if (!enabled || text0.isBlank()) return
        val text = fr.navgps.app.navigation.SpeechText.forSpeech(text0)
        val myGen = if (urgent) generation.incrementAndGet().also { stopCurrent() } else generation.get()
        executor.execute {
            if (generation.get() != myGen) return@execute // annulée par une annonce plus urgente
            val engine = piper
            if (engine != null) speakPiper(engine, text, myGen) else speakAndroid(text, urgent)
        }
    }

    private fun speakPiper(engine: OfflineTts, text: String, myGen: Long) {
        try {
            val audio = engine.generate(text = text, sid = speakerId, speed = speed)
            if (generation.get() != myGen || audio.samples.isEmpty()) return
            val pcm = toPcm16(audio.samples, volume)
            val track = AudioTrack.Builder()
                .setAudioAttributes(attributes)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(audio.sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(pcm.size * 2)
                .build()
            track.write(pcm, 0, pcm.size)
            currentTrack = track
            audioManager.requestAudioFocus(focusRequest)
            track.play()
            // Attendre la fin de la lecture (ou une interruption)
            val durationMs = pcm.size * 1000L / audio.sampleRate
            val end = System.currentTimeMillis() + durationMs + 150
            while (System.currentTimeMillis() < end && generation.get() == myGen) Thread.sleep(40)
            runCatching { track.stop() }
            track.release()
            if (currentTrack === track) currentTrack = null
            audioManager.abandonAudioFocusRequest(focusRequest)
        } catch (t: Throwable) {
            Log.w(TAG, "Erreur Piper, repli Android", t)
            speakAndroid(text, true)
        }
    }

    private fun speakAndroid(text: String, urgent: Boolean) {
        ensureAndroidTts()
        // Attendre l'initialisation du moteur (au plus 3 s)
        var waited = 0
        while (!androidReady && waited < 3000) { Thread.sleep(100); waited += 100 }
        val tts = androidTts ?: return
        tts.setSpeechRate(speed)
        tts.speak(text, if (urgent) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, "nav-${System.nanoTime()}")
    }

    private fun stopCurrent() {
        currentTrack?.let { runCatching { it.pause(); it.flush() } }
        androidTts?.stop()
    }

    fun stop() {
        generation.incrementAndGet()
        stopCurrent()
    }

    fun shutdown() {
        stop()
        executor.execute {
            piper?.release()
            piper = null
            androidTts?.shutdown()
            androidTts = null
        }
        executor.shutdown()
    }

    private fun toPcm16(samples: FloatArray, gain: Float): ShortArray {
        val out = ShortArray(samples.size)
        for (i in samples.indices) {
            val v = (samples[i] * gain).coerceIn(-1f, 1f)
            out[i] = (v * Short.MAX_VALUE).toInt().toShort()
        }
        return out
    }

    companion object { private const val TAG = "VoiceGuide" }
}

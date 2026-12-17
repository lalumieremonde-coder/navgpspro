package fr.navgps.app.voice

import android.media.AudioFormat
import android.speech.tts.SynthesisCallback
import android.speech.tts.SynthesisRequest
import android.speech.tts.TextToSpeech
import android.speech.tts.TextToSpeechService
import android.speech.tts.Voice
import fr.navgps.app.NavGpsApp
import fr.navgps.app.navigation.SpeechText
import com.k2fsa.sherpa.onnx.OfflineTts
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.util.Locale

/**
 * Moteur de synthèse vocale d'Android : les voix téléchargées dans NavGPS Pro
 * deviennent utilisables par les autres applications (Paramètres › Synthèse vocale).
 */
class NavGpsTtsService : TextToSpeechService() {
    private val app get() = application as NavGpsApp
    @Volatile private var stopped = false
    private var loaded: VoiceInfo? = null
    private var engine: OfflineTts? = null
    private var current: VoiceInfo? = null

    private fun installed(): List<VoiceInfo> =
        VoiceCatalog.voices.filter { it.id != VoiceCatalog.ANDROID_TTS && app.voiceStore.isInstalled(it) }

    private fun isFrench(lang: String?) = lang != null && (lang.equals("fra", true) || lang.equals("fr", true))

    private fun defaultVoice(): VoiceInfo? {
        val list = installed()
        val chosen = runCatching { runBlocking { app.settings.settings.first().voiceId } }.getOrNull()
        return list.firstOrNull { it.id == chosen } ?: list.firstOrNull()
    }

    override fun onIsLanguageAvailable(lang: String?, country: String?, variant: String?): Int = when {
        !isFrench(lang) || installed().isEmpty() -> TextToSpeech.LANG_NOT_SUPPORTED
        country.isNullOrEmpty() -> TextToSpeech.LANG_AVAILABLE
        country.equals("FRA", true) || country.equals("FR", true) -> TextToSpeech.LANG_COUNTRY_AVAILABLE
        else -> TextToSpeech.LANG_AVAILABLE
    }

    override fun onGetLanguage(): Array<String> = arrayOf("fra", "FRA", "")

    override fun onLoadLanguage(lang: String?, country: String?, variant: String?): Int {
        val r = onIsLanguageAvailable(lang, country, variant)
        if (r >= TextToSpeech.LANG_AVAILABLE) current = current ?: defaultVoice()
        return r
    }

    override fun onGetVoices(): List<Voice> = installed().map {
        Voice(it.id, Locale.FRANCE, Voice.QUALITY_VERY_HIGH, Voice.LATENCY_NORMAL, false, emptySet())
    }

    override fun onIsValidVoiceName(voiceName: String?): Int =
        if (installed().any { it.id == voiceName }) TextToSpeech.SUCCESS else TextToSpeech.ERROR

    override fun onLoadVoice(voiceName: String?): Int {
        val v = installed().firstOrNull { it.id == voiceName } ?: return TextToSpeech.ERROR
        current = v
        return TextToSpeech.SUCCESS
    }

    override fun onGetDefaultVoiceNameFor(lang: String?, country: String?, variant: String?): String? =
        if (isFrench(lang)) defaultVoice()?.id else null

    override fun onStop() { stopped = true }

    @Synchronized
    private fun engineFor(v: VoiceInfo): OfflineTts? {
        if (loaded?.archive == v.archive && engine != null) { loaded = v; return engine }
        engine?.release(); engine = null; loaded = null
        val dir = app.voiceStore.installedDir(v) ?: return null
        return runCatching { SherpaVoices.create(v, dir) }.getOrNull()?.also { engine = it; loaded = v }
    }

    override fun onSynthesizeText(request: SynthesisRequest, callback: SynthesisCallback) {
        stopped = false
        val v = installed().firstOrNull { it.id == request.voiceName }
            ?: current?.takeIf { app.voiceStore.isInstalled(it) }
            ?: defaultVoice()
        if (v == null || !isFrench(request.language.ifEmpty { "fra" })) { callback.error(); return }
        val text = SpeechText.forSpeech(request.charSequenceText?.toString() ?: request.text ?: "")
        if (text.isBlank()) { callback.start(22050, AudioFormat.ENCODING_PCM_16BIT, 1); callback.done(); return }
        val audio = synchronized(this) {
            val tts = engineFor(v) ?: return@synchronized null
            runCatching { SherpaVoices.generate(tts, v, text, (request.speechRate / 100f).coerceIn(0.5f, 2.5f)) }.getOrNull()
        }
        if (audio == null || stopped) { callback.error(); return }
        if (callback.start(audio.sampleRate, AudioFormat.ENCODING_PCM_16BIT, 1) != TextToSpeech.SUCCESS) return
        val samples = audio.samples
        val bytes = ByteArray(samples.size * 2)
        for (i in samples.indices) {
            val s = (samples[i].coerceIn(-1f, 1f) * 32767f).toInt()
            bytes[2 * i] = (s and 0xff).toByte()
            bytes[2 * i + 1] = (s shr 8 and 0xff).toByte()
        }
        val max = callback.maxBufferSize.coerceAtLeast(1024)
        var off = 0
        while (off < bytes.size && !stopped) {
            val n = minOf(max, bytes.size - off)
            if (callback.audioAvailable(bytes, off, n) != TextToSpeech.SUCCESS) break
            off += n
        }
        callback.done()
    }

    override fun onDestroy() {
        synchronized(this) { engine?.release(); engine = null; loaded = null }
        super.onDestroy()
    }
}

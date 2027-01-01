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
    private var piperInfo: VoiceInfo? = null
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
        wantedVoice = voiceId
        executor.execute { loadVoice(voiceId) }
    }

    /** Voix choisie (rechargée au besoin après une libération de mémoire). */
    @Volatile private var wantedVoice: String? = null

    /**
     * Android manque de mémoire et l'application est en arrière-plan sans guidage : le modèle de la voix
     * (jusqu'à 130 Mo) est libéré ; il est rechargé à la prochaine annonce.
     */
    fun trimMemory() {
        executor.execute {
            if (piper == null) return@execute
            piper?.release(); piper = null; piperVoiceId = null; piperInfo = null
            log("info", "voix libérée de la mémoire (application en arrière-plan)")
        }
    }

    /** Voix Android choisie (nom), ou null = voix française par défaut du téléphone. */
    @Volatile private var androidVoiceName: String? = null

    private fun loadVoice(voiceId: String) {
        androidVoiceName = voiceId.removePrefix(VoiceCatalog.ANDROID_PREFIX).takeIf { voiceId.startsWith(VoiceCatalog.ANDROID_PREFIX) }
        if (voiceId == piperVoiceId && piper != null) return
        // Autre voix du même modèle (Supertonic, UPMC) : pas besoin de recharger le modèle
        val same = VoiceCatalog.byId(voiceId)
        val cur = piperInfo
        if (same != null && cur != null && piper != null && same.archive == cur.archive) {
            piperVoiceId = voiceId; speakerId = same.speakerId; piperInfo = same
            return
        }
        piper?.release()
        piper = null
        piperVoiceId = null
        piperInfo = null
        val info = VoiceCatalog.byId(voiceId)
        val dir = info?.let { voiceStore.installedDir(it) }
        if (info != null && dir != null) {
            try {
                piper = SherpaVoices.create(info, dir)
                piperVoiceId = voiceId
                speakerId = info.speakerId
                piperInfo = info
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

    /** Applique la voix Android choisie (sinon voix française par défaut). */
    private fun applyAndroidVoice(tts: TextToSpeech) {
        val name = androidVoiceName
        val v = name?.let { n -> runCatching { tts.voices?.firstOrNull { it.name == n } }.getOrNull() }
        if (v != null) { if (tts.voice?.name != v.name) runCatching { tts.voice = v } }
        else if (tts.voice?.locale?.language != "fr") runCatching { tts.language = Locale.FRANCE }
    }

    /** Voix françaises du moteur de synthèse Android (Google, Samsung…), pour le choix dans Réglages. */
    fun androidFrenchVoices(onResult: (List<android.speech.tts.Voice>) -> Unit) {
        executor.execute {
            ensureAndroidTts()
            var waited = 0
            while (!androidReady && waited < 3000) { Thread.sleep(100); waited += 100 }
            val list = runCatching { androidTts?.voices?.filter { it.locale.language == "fr" && !it.isNetworkConnectionRequired }
                ?.sortedWith(compareBy({ it.locale.country != "FR" }, { it.name })) }.getOrNull().orEmpty()
            onResult(list)
        }
    }

    /** Numéro de la dernière annonce urgente : les annonces ordinaires plus anciennes, pas encore dites, sont abandonnées. */
    private val lastUrgentSeq = AtomicLong(-1)
    private val seqCounter = AtomicLong(0)

    /**
     * Prononce [text]. Une annonce n'est JAMAIS coupée par la suivante : elles sont dites l'une après l'autre.
     * Une annonce urgente (consigne immédiate) passe avant les annonces ordinaires encore en attente, qui sont
     * abandonnées ; une annonce qui attend depuis plus de [maxAgeMs] n'est plus d'actualité et n'est pas dite.
     */
    fun speak(text0: String, urgent: Boolean = false, maxAgeMs: Long = 15_000, onDone: (() -> Unit)? = null,
              refresh: (() -> String?)? = null) {
        if (!enabled || text0.isBlank()) { onDone?.invoke(); return }
        val myGen = generation.get()
        val seq = seqCounter.incrementAndGet()
        if (urgent) lastUrgentSeq.set(seq)
        val queuedAt = System.currentTimeMillis()
        executor.execute {
            try {
                if (generation.get() != myGen) { log("arrêtée", text0); return@execute } // tout a été arrêté (fin du guidage…)
                if (!urgent && lastUrgentSeq.get() > seq) { log("remplacée par une consigne immédiate", text0); return@execute }
                val waited = System.currentTimeMillis() - queuedAt
                if (waited > maxAgeMs) { log("trop ancienne (${waited / 1000} s)", text0); return@execute }
                // Annonce qui a attendu : texte remis à jour (distance actuelle) ou abandonnée si plus utile
                val t0 = if (refresh != null && waited > 2_000) runCatching { refresh() }.getOrNull() ?: run { log("plus utile après ${waited / 1000} s", text0); return@execute } else text0
                val text = fr.navgps.app.navigation.SpeechText.forSpeech(t0)
                val start = System.currentTimeMillis()
                // Voix libérée pendant que l'application était en arrière-plan : rechargée
                if (piper == null) wantedVoice?.let { w -> if (VoiceCatalog.byId(w) != null) runCatching { loadVoice(w) } }
                val engine = piper
                if (engine != null) speakPiper(engine, text, myGen) else speakAndroid(text, myGen)
                log("dite (attente ${waited / 1000} s, durée ${(System.currentTimeMillis() - start) / 1000} s)", t0)
            } finally { onDone?.let { runCatching { it() } } }
        }
    }

    /** Journal des dernières annonces (Réglages › Guidage vocal › Journal des annonces), pour comprendre une annonce manquée. */
    private val journal = java.util.ArrayDeque<String>()
    private fun log(status: String, text: String) {
        val line = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.FRANCE).format(java.util.Date()) + " · " + status + " · " + text.take(140)
        synchronized(journal) { journal.addLast(line); while (journal.size > 200) journal.removeFirst() }
    }
    fun note(text: String) = log("info", text)
    fun journalText(): String = synchronized(journal) { journal.joinToString("\n") }

    /**
     * Son d'alerte, dans la même file que les annonces : il ne coupe pas une phrase en cours,
     * et la phrase qui l'accompagne suit juste après.
     */
    fun playSound(id: String, maxAgeMs: Long = 10_000) {
        if (!enabled || id == "none") return
        val myGen = generation.get()
        val queuedAt = System.currentTimeMillis()
        executor.execute {
            if (generation.get() != myGen || System.currentTimeMillis() - queuedAt > maxAgeMs) return@execute
            runCatching {
                val remote = AudioOut.isRemote(context, audioManager, attributes)
                audioManager.requestAudioFocus(focusRequest)
                AudioOut.sleep(AudioOut.leadMs(remote), { false })
                AlertSounds.playBlocking(context, id, volume.coerceAtMost(1f), extraMs = if (remote) AudioOut.tailMs(true) else 0L)
                audioManager.abandonAudioFocusRequest(focusRequest)
            }
        }
    }

    /** Gain des voix téléchargées : le niveau est d'abord normalisé (crête à 90 %), puis multiplié par [volume]. */
    private fun gainFor(samples: FloatArray): Float {
        var peak = 0f
        for (v in samples) { val a = kotlin.math.abs(v); if (a > peak) peak = a }
        val norm = if (peak > 0.01f) (0.9f / peak).coerceIn(1f, 4f) else 1f
        return norm * volume
    }

    private var lastRemoteDevice: Int? = -1

    private fun speakPiper(engine: OfflineTts, text: String, myGen: Long) {
        try {
            val audio = piperInfo?.let { SherpaVoices.generate(engine, it, text, speed) } ?: engine.generate(text = text, sid = speakerId, speed = speed)
            if (generation.get() != myGen || audio.samples.isEmpty()) return
            val pcm = toPcm16(audio.samples, gainFor(audio.samples))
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
            val remote = AudioOut.isRemote(context, audioManager, attributes)
            val cancelled = { generation.get() != myGen }
            audioManager.requestAudioFocus(focusRequest)
            // Android Auto / Bluetooth : laisser la voiture ouvrir son canal avant de parler
            AudioOut.sleep(AudioOut.leadMs(remote), cancelled)
            track.play()
            // Attendre la fin RÉELLE de la lecture (sortie lointaine : plusieurs centaines de ms de retard), puis une marge
            AudioOut.awaitEnd(track, pcm.size, audio.sampleRate, remote, cancelled)
            AudioOut.sleep(AudioOut.tailMs(remote), cancelled)
            if (remote) { val dev = runCatching { track.routedDevice?.type }.getOrNull(); if (dev != lastRemoteDevice) { lastRemoteDevice = dev; note("sortie voiture / Bluetooth (type $dev)") } }
            runCatching { track.stop() }
            track.release()
            if (currentTrack === track) currentTrack = null
            audioManager.abandonAudioFocusRequest(focusRequest)
        } catch (t: Throwable) {
            Log.w(TAG, "Erreur Piper, repli Android", t)
            speakAndroid(text, myGen)
        }
    }

    /** Renforcement du volume de la voix Android (au-delà de 100 %). */
    private var enhancer: android.media.audiofx.LoudnessEnhancer? = null
    private var sessionId = 0

    private fun speakAndroid(text: String, myGen: Long) {
        ensureAndroidTts()
        // Attendre l'initialisation du moteur (au plus 3 s)
        var waited = 0
        while (!androidReady && waited < 3000) { Thread.sleep(100); waited += 100 }
        val tts = androidTts ?: return
        applyAndroidVoice(tts)
        tts.setSpeechRate(speed)
        val params = android.os.Bundle()
        params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, volume.coerceIn(0f, 1f))
        if (volume > 1f) runCatching {
            if (sessionId == 0) sessionId = audioManager.generateAudioSessionId()
            if (enhancer == null) enhancer = android.media.audiofx.LoudnessEnhancer(sessionId)
            enhancer?.setTargetGain(((volume - 1f) * 1500).toInt().coerceIn(0, 1500))
            enhancer?.enabled = true
            params.putInt(TextToSpeech.Engine.KEY_PARAM_SESSION_ID, sessionId)
        }
        // Focus audio pendant la phrase : sans lui, Android Auto n'ouvre pas le canal « guidage » de la voiture
        val remote = AudioOut.isRemote(context, audioManager, attributes)
        val cancelled = { generation.get() != myGen }
        runCatching { audioManager.requestAudioFocus(focusRequest) }
        AudioOut.sleep(AudioOut.leadMs(remote), cancelled)
        tts.speak(text, TextToSpeech.QUEUE_ADD, params, "nav-${System.nanoTime()}")
        // Attendre la fin de la phrase avant la suivante (elle n'est jamais coupée)
        val start = System.currentTimeMillis()
        Thread.sleep(150)
        while (generation.get() == myGen && System.currentTimeMillis() - start < 30_000) {
            if (!tts.isSpeaking && System.currentTimeMillis() - start > 600) break
            Thread.sleep(50)
        }
        AudioOut.sleep(if (remote) AudioOut.tailMs(true) else 0L, cancelled)
        runCatching { audioManager.abandonAudioFocusRequest(focusRequest) }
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
            var v = samples[i] * gain
            // Limiteur doux : au-delà de 80 %, on arrondit les crêtes au lieu de les écrêter (pas de grésillement)
            val a = kotlin.math.abs(v)
            if (a > 0.8f) v = kotlin.math.sign(v) * (0.8f + 0.2f * kotlin.math.tanh((a - 0.8f) / 0.2f))
            out[i] = (v * Short.MAX_VALUE).toInt().toShort()
        }
        return out
    }

    companion object { private const val TAG = "VoiceGuide" }
}

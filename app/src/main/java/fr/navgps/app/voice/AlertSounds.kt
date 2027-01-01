package fr.navgps.app.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import android.net.Uri
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Sons des alertes (zones de danger, excès de vitesse, perte du GPS) : 30 sons intégrés, fabriqués
 * par l'application (aucun fichier), ou un son du téléphone / un fichier audio choisi par l'utilisateur.
 * Identifiant : « tone:N », « uri:content://… », « none ».
 */
object AlertSounds {
    /** Une note : fréquence de départ et d'arrivée (glissando), durée, timbre. */
    private class Note(val f0: Double, val ms: Int, val f1: Double = f0, val wave: Wave = Wave.SINE, val gapMs: Int = 40)
    private enum class Wave { SINE, BELL, SOFT_SQUARE, PLUCK }
    class Sound(val name: String, internal val notes: List<Any>)

    private fun n(f0: Double, ms: Int, f1: Double = f0, w: Wave = Wave.SINE, gap: Int = 40) = Note(f0, ms, f1, w, gap)
    private const val C5 = 523.25; private const val D5 = 587.33; private const val E5 = 659.25; private const val F5 = 698.46
    private const val G5 = 783.99; private const val A5 = 880.0; private const val B5 = 987.77; private const val C6 = 1046.5
    private const val E6 = 1318.5; private const val G4 = 392.0; private const val A4 = 440.0; private const val C4 = 261.63

    val sounds: List<Sound> = listOf(
        Sound("Carillon doux", listOf(n(E5, 260, w = Wave.BELL), n(C5, 420, w = Wave.BELL))),
        Sound("Double bip", listOf(n(A5, 120), n(A5, 120))),
        Sound("Triple bip", listOf(n(B5, 90), n(B5, 90), n(B5, 90))),
        Sound("Bip aigu", listOf(n(C6 * 1.25, 180))),
        Sound("Bip grave", listOf(n(A4, 260))),
        Sound("Alerte montante", listOf(n(A4, 380, A5 * 1.5))),
        Sound("Alerte descendante", listOf(n(A5 * 1.5, 380, A4))),
        Sound("Ding", listOf(n(C6, 600, w = Wave.BELL))),
        Sound("Dong", listOf(n(G4, 800, w = Wave.BELL))),
        Sound("Ding-dong", listOf(n(E5, 380, w = Wave.BELL), n(C5, 600, w = Wave.BELL))),
        Sound("Clochette", listOf(n(E6, 220, w = Wave.BELL, gap = 10), n(E6, 220, w = Wave.BELL, gap = 10), n(E6, 400, w = Wave.BELL))),
        Sound("Gong", listOf(n(C4 * 0.75, 1200, w = Wave.BELL))),
        Sound("Sonar", listOf(n(1200.0, 500, 1150.0, Wave.BELL, 300), n(1200.0, 500, 1150.0, Wave.BELL))),
        Sound("Sirène courte", listOf(n(700.0, 250, 1100.0, gap = 0), n(1100.0, 250, 700.0, gap = 0), n(700.0, 250, 1100.0))),
        Sound("Klaxon doux", listOf(n(A4, 180, w = Wave.SOFT_SQUARE), n(A4, 260, w = Wave.SOFT_SQUARE))),
        Sound("Arpège majeur", listOf(n(C5, 110, gap = 10), n(E5, 110, gap = 10), n(G5, 110, gap = 10), n(C6, 260))),
        Sound("Arpège mineur", listOf(n(A4, 120, gap = 10), n(C5, 120, gap = 10), n(E5, 260))),
        Sound("Trille", (1..8).map { if (it % 2 == 0) n(E6, 50, gap = 0) else n(C6 * 1.1, 50, gap = 0) }),
        Sound("Pouet", listOf(n(330.0, 300, 300.0, Wave.SOFT_SQUARE))),
        Sound("Goutte d'eau", listOf(n(1400.0, 160, 600.0, Wave.PLUCK))),
        Sound("Cristal", listOf(n(E6 * 1.5, 500, w = Wave.BELL), n(E6 * 2, 600, w = Wave.BELL))),
        Sound("Xylophone", listOf(n(G5, 140, w = Wave.PLUCK, gap = 20), n(C6, 140, w = Wave.PLUCK, gap = 20), n(E6, 260, w = Wave.PLUCK))),
        Sound("Notification", listOf(n(G5, 120, gap = 20), n(D5 * 2, 220))),
        Sound("Avertissement", listOf(n(A5, 220, w = Wave.SOFT_SQUARE, gap = 120), n(A5, 220, w = Wave.SOFT_SQUARE, gap = 120), n(A5, 220, w = Wave.SOFT_SQUARE))),
        Sound("Bourdon", listOf(n(150.0, 500, w = Wave.SOFT_SQUARE))),
        Sound("Signal radio", listOf(n(1000.0, 80, gap = 60), n(1000.0, 80, gap = 60), n(1000.0, 240))),
        Sound("Trois notes", listOf(n(C5, 160, gap = 30), n(F5, 160, gap = 30), n(A5, 300))),
        Sound("Pulsation", (1..4).map { n(520.0, 70, gap = 70) }),
        Sound("Tic-tac", listOf(n(2000.0, 30, w = Wave.PLUCK, gap = 250), n(1500.0, 30, w = Wave.PLUCK, gap = 250), n(2000.0, 30, w = Wave.PLUCK, gap = 250), n(1500.0, 30, w = Wave.PLUCK))),
        Sound("Fanfare", listOf(n(G4, 120, w = Wave.SOFT_SQUARE, gap = 20), n(C5, 120, w = Wave.SOFT_SQUARE, gap = 20), n(E5, 120, w = Wave.SOFT_SQUARE, gap = 20), n(G5, 360, w = Wave.SOFT_SQUARE))),
    )

    private const val RATE = 44_100

    /** Échantillons du son intégré n° [index] (exposé pour les tests). */
    fun pcm(index: Int): ShortArray {
        val notes = sounds[index].notes.filterIsInstance<Note>()
        val out = ArrayList<Short>()
        for (nt in notes) {
            val len = RATE * nt.ms / 1000
            var phase = 0.0
            for (i in 0 until len) {
                val t = i.toDouble() / len
                val f = nt.f0 + (nt.f1 - nt.f0) * t
                phase += 2 * PI * f / RATE
                val env = when (nt.wave) {
                    Wave.BELL -> exp(-4.0 * t) * minOf(1.0, i / (RATE * 0.004))
                    Wave.PLUCK -> exp(-9.0 * t) * minOf(1.0, i / (RATE * 0.002))
                    else -> minOf(1.0, i / (RATE * 0.008), (len - i) / (RATE * 0.025))
                }
                val v = when (nt.wave) {
                    Wave.SINE -> sin(phase)
                    Wave.BELL -> 0.7 * sin(phase) + 0.2 * sin(phase * 2.76) + 0.1 * sin(phase * 5.4)
                    Wave.PLUCK -> 0.8 * sin(phase) + 0.2 * sin(phase * 2)
                    Wave.SOFT_SQUARE -> (sin(phase) + sin(3 * phase) / 3 + sin(5 * phase) / 5) * 0.8
                }
                out += (v * env * 0.85 * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort()
            }
            repeat(RATE * nt.gapMs / 1000) { out += 0 }
        }
        return out.toShortArray()
    }

    /** Nom affiché d'un son. */
    fun label(id: String, context: Context? = null): String = when {
        id == "none" -> "Aucun son"
        id.startsWith("tone:") -> sounds.getOrNull(id.removePrefix("tone:").toIntOrNull() ?: -1)?.name ?: "Carillon doux"
        id.startsWith("uri:") -> context?.let { c ->
            runCatching {
                val u = Uri.parse(id.removePrefix("uri:"))
                android.media.RingtoneManager.getRingtone(c, u)?.getTitle(c)
            }.getOrNull()
        } ?: "Son personnel"
        else -> "Carillon doux"
    }

    private val attrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    /** Joue le son [id] et attend sa fin (au plus [maxMs]). À appeler hors du fil principal. */
    fun playBlocking(context: Context, id: String, volume: Float = 1f, maxMs: Long = 6_000, extraMs: Long = 0) {
        when {
            id == "none" -> return
            id.startsWith("uri:") -> runCatching {
                val mp = MediaPlayer()
                mp.setAudioAttributes(attrs)
                mp.setDataSource(context, Uri.parse(id.removePrefix("uri:")))
                mp.setVolume(volume.coerceIn(0f, 1f), volume.coerceIn(0f, 1f))
                mp.prepare()
                mp.start()
                val end = System.currentTimeMillis() + minOf(maxMs, mp.duration.toLong().coerceAtLeast(300))
                while (mp.isPlaying && System.currentTimeMillis() < end) Thread.sleep(40)
                if (extraMs > 0) Thread.sleep(extraMs) // sortie lointaine (voiture) : fin réellement jouée
                runCatching { mp.stop() }
                mp.release()
            }.onFailure { playBlocking(context, "tone:0", volume, maxMs, extraMs) }
            else -> runCatching {
                val idx = (id.removePrefix("tone:").toIntOrNull() ?: 0).coerceIn(0, sounds.size - 1)
                val pcm = pcm(idx)
                val track = AudioTrack.Builder()
                    .setAudioAttributes(attrs)
                    .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(pcm.size * 2)
                    .build()
                track.write(pcm, 0, pcm.size)
                track.setVolume(volume.coerceIn(0f, 1f))
                track.play()
                Thread.sleep(minOf(maxMs, pcm.size * 1000L / RATE + 80) + extraMs)
                runCatching { track.stop() }
                track.release()
            }
        }
    }
}

package fr.navgps.app.voice

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.os.Build

/**
 * Sortie audio : haut-parleur du téléphone, ou sortie « lointaine » (Android Auto, Bluetooth, USB) qui a un
 * long retard (plusieurs centaines de ms). Sur une sortie lointaine, couper la lecture ou rendre le « focus
 * audio » à la fin théorique de la phrase coupe la phrase : la voiture n'en entend que le début, voire rien.
 */
object AudioOut {
    private val remoteTypes = buildSet {
        addAll(listOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_USB_ACCESSORY, AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_LINE_DIGITAL,
            AudioDeviceInfo.TYPE_IP, AudioDeviceInfo.TYPE_BUS))
        if (Build.VERSION.SDK_INT >= 26) add(AudioDeviceInfo.TYPE_USB_HEADSET)
        if (Build.VERSION.SDK_INT >= 31) { add(AudioDeviceInfo.TYPE_BLE_HEADSET); add(AudioDeviceInfo.TYPE_BLE_SPEAKER) }
        if (Build.VERSION.SDK_INT >= 33) add(AudioDeviceInfo.TYPE_BLE_BROADCAST)
    }

    /** Android Auto (mode voiture du téléphone) ou sortie Bluetooth / USB / voiture. */
    fun isRemote(context: Context, am: AudioManager, attrs: AudioAttributes): Boolean = runCatching {
        val car = (context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager)?.currentModeType == Configuration.UI_MODE_TYPE_CAR
        if (car) return@runCatching true
        if (Build.VERSION.SDK_INT >= 33) am.getAudioDevicesForAttributes(attrs).any { it.type in remoteTypes }
        else @Suppress("DEPRECATION") am.isBluetoothA2dpOn
    }.getOrDefault(false)

    /** Délai entre la prise du focus audio et le début de la lecture (la voiture ouvre son canal « guidage »). */
    fun leadMs(remote: Boolean) = if (remote) 400L else 0L
    /** Délai après la fin de la lecture avant de couper et rendre le focus (retard de la sortie). */
    fun tailMs(remote: Boolean) = if (remote) 1_200L else 150L

    /**
     * Attend la fin réelle de la lecture d'une piste statique de [frames] échantillons : position de lecture,
     * et position réellement jouée sur la sortie quand le système la donne. Au plus la durée + 3 s.
     */
    fun awaitEnd(track: AudioTrack, frames: Int, sampleRate: Int, remote: Boolean, cancelled: () -> Boolean) {
        val durationMs = frames * 1000L / sampleRate
        val deadline = System.currentTimeMillis() + durationMs + 3_000
        val ts = AudioTimestamp()
        var headDoneAt = 0L
        while (!cancelled() && System.currentTimeMillis() < deadline) {
            val head = runCatching { track.playbackHeadPosition }.getOrDefault(0)
            if (head >= frames) {
                if (headDoneAt == 0L) headDoneAt = System.currentTimeMillis()
                // La sortie peut avoir du retard sur la position de lecture : position effectivement jouée si connue
                // (attente bornée : certains téléphones ne la font jamais arriver tout à fait au bout)
                val played = runCatching { if (track.getTimestamp(ts)) ts.framePosition else -1L }.getOrDefault(-1L)
                if (played < 0 || played >= frames - sampleRate / 50) return
                if (System.currentTimeMillis() - headDoneAt > (if (remote) 2_000 else 250)) return
            }
            Thread.sleep(30)
        }
    }

    fun sleep(ms: Long, cancelled: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!cancelled() && System.currentTimeMillis() < end) Thread.sleep(20)
    }
}

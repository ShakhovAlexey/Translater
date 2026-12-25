package lab.printix.drive

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/**
 * Писк о превышении. Звучит как подсказка навигатора: машина по Bluetooth
 * приглушает радио и проигрывает его, как голос Waze.
 * Режим «динамик телефона» — всегда из самого телефона, мимо машины и наушников.
 */
object Beeper {
    private const val RATE = 44100
    private val main = Handler(Looper.getMainLooper())

    private fun pcm(hard: Boolean): ShortArray {
        // обычный: один писк 1000 Гц; сильное превышение: два писка повыше
        val beeps = if (hard) 2 else 1
        val f = if (hard) 1400.0 else 1000.0
        val one = (RATE * 0.22).toInt(); val gap = (RATE * 0.12).toInt()
        val out = ShortArray(beeps * one + (beeps - 1) * gap)
        for (b in 0 until beeps) {
            val start = b * (one + gap)
            for (i in 0 until one) {
                val env = min(1.0, min(i, one - i) / (RATE * 0.01)) // плавно, без щелчков
                out[start + i] = (sin(2 * PI * f * i / RATE) * env * 0.9 * Short.MAX_VALUE).toInt().toShort()
            }
        }
        return out
    }

    fun beep(c: Context, hard: Boolean) {
        try {
            val am = c.getSystemService(AudioManager::class.java)
            val speaker = Prefs.soundOut == 1
            val attrs = AudioAttributes.Builder()
                .setUsage(if (speaker) AudioAttributes.USAGE_ALARM else AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            val data = pcm(hard)
            val track = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(data.size * 2).build()
            track.write(data, 0, data.size)
            if (speaker) am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }?.let { track.setPreferredDevice(it) }
            // приглушить музыку/радио на время писка
            val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(attrs).build()
            am.requestAudioFocus(focus)
            track.play()
            val ms = data.size * 1000L / RATE + 150
            main.postDelayed({
                try { track.stop() } catch (_: Exception) {}
                track.release(); am.abandonAudioFocusRequest(focus)
            }, ms)
        } catch (_: Exception) {}
    }
}

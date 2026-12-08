package app.ezcall.android

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import java.io.File
import java.net.ServerSocket

/**
 * Karexi KS4 firmware (Android 8.1, msm8909). The firmware's init service karexi-talkd runs as root and owns the
 * modem mixer routes. The app only writes 1 or 0 to the flag file in its files directory, and then records the
 * modem downlink and injects uplink through STREAM_MUSIC.
 */
internal object KarexiTalk {
    private const val TALKD = "/system/etc/karexi-talkd.sh"
    private const val FLAG = "karexi_talk"
    private var listener: ServerSocket? = null

    val present: Boolean by lazy { File(TALKD).exists() }

    fun setActive(context: Context, on: Boolean) {
        runCatching { File(context.filesDir, FLAG).writeText(if (on) "1" else "0") }
    }

    @Synchronized
    fun ensureServer(context: Context, port: Int, token: ByteArray) {
        if (listener?.isClosed == false) return
        listener = CallAudioServer.serveInProcess(context.applicationContext, port, token)
    }

    // The firmware grants CAPTURE_AUDIO_OUTPUT through privapp-permissions; RECORD_AUDIO is removed from this manifest.
    @SuppressLint("MissingPermission")
    fun openDownlink(): AudioRecord? {
        val rate = AudioBridge.SAMPLE_RATE
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return null
        for (source in intArrayOf(MediaRecorder.AudioSource.VOICE_DOWNLINK, MediaRecorder.AudioSource.VOICE_CALL)) {
            val record = runCatching {
                AudioRecord(source, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, min * 4)
            }.getOrNull() ?: continue
            if (record.state == AudioRecord.STATE_INITIALIZED) {
                runCatching { record.startRecording() }
                if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) return record
            }
            record.release()
        }
        return null
    }

    fun openUplink(): AudioTrack? {
        val rate = AudioBridge.SAMPLE_RATE
        val min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return null
        val track = runCatching {
            AudioTrack(AudioManager.STREAM_MUSIC, rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT,
                maxOf(min, rate / 50 * 2 * 4), AudioTrack.MODE_STREAM)
        }.getOrNull() ?: return null
        if (track.state != AudioTrack.STATE_INITIALIZED) {
            track.release()
            return null
        }
        track.setVolume(1f)
        return track
    }
}

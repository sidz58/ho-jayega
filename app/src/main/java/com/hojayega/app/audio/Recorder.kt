package com.hojayega.app.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/** Records 16 kHz mono speech as WAV. It stops on [stop], or at 28 seconds because Saaras accepts up to 30. */
class Recorder {
    @Volatile private var running = false
    private val loudness = MutableStateFlow(0f)
    /** Current loudness from 0 to 1, for the mic animation. */
    val level: StateFlow<Float> = loudness

    fun stop() { running = false }

    @SuppressLint("MissingPermission") // the caller checks RECORD_AUDIO first
    suspend fun record(): ByteArray = withContext(Dispatchers.IO) {
        val size = maxOf(AudioRecord.getMinBufferSize(RATE, CHANNEL, FORMAT), 3_200)
        val mic = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, CHANNEL, FORMAT, size * 2)
        check(mic.state == AudioRecord.STATE_INITIALIZED) { "The microphone is busy" }
        val pcm = ByteArrayOutputStream()
        try {
            running = true
            mic.startRecording()
            val buffer = ByteArray(3_200)
            while (running && pcm.size() < RATE * 2 * 28) {
                val read = mic.read(buffer, 0, buffer.size)
                if (read <= 0) break
                pcm.write(buffer, 0, read)
                loudness.value = peak(buffer, read)
            }
        } finally {
            running = false
            loudness.value = 0f
            runCatching { mic.stop() }
            mic.release()
        }
        wav(pcm.toByteArray())
    }

    companion object {
        private const val RATE = 16_000
        private const val CHANNEL = AudioFormat.CHANNEL_IN_MONO
        private const val FORMAT = AudioFormat.ENCODING_PCM_16BIT

        private fun peak(buffer: ByteArray, size: Int): Float {
            var top = 0
            for (i in 0 until size - 1 step 2) top = maxOf(top, abs((buffer[i + 1].toInt() shl 8) or (buffer[i].toInt() and 0xFF)))
            return (top / 12_000f).coerceAtMost(1f)
        }

        fun wav(pcm: ByteArray): ByteArray = ByteBuffer.allocate(44 + pcm.size).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(36 + pcm.size).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1).putShort(1).putInt(RATE).putInt(RATE * 2).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(pcm.size).put(pcm).array()
    }
}

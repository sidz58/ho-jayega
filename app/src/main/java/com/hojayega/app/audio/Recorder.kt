package com.hojayega.app.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/** Where speech comes from. Tests replace the real microphone with canned audio. */
interface Mic {
    /** Current loudness from 0 to 1, for the animation. */
    val level: StateFlow<Float>
    /** Passes on 0.1 second pieces of 16 kHz, 16-bit mono sound until [stop], cancellation, or [maxBytes]. */
    suspend fun stream(maxBytes: Long, onChunk: (ByteArray) -> Unit)
    fun stop()
}

class Recorder : Mic {
    @Volatile private var running = false
    private val loudness = MutableStateFlow(0f)
    override val level: StateFlow<Float> = loudness

    override fun stop() { running = false }

    @SuppressLint("MissingPermission") // the caller checks RECORD_AUDIO first
    override suspend fun stream(maxBytes: Long, onChunk: (ByteArray) -> Unit) {
        running = true
        withContext(Dispatchers.IO) {
            val size = maxOf(AudioRecord.getMinBufferSize(RATE, CHANNEL, FORMAT), CHUNK)
            val mic = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, CHANNEL, FORMAT, size * 4)
            try {
                check(mic.state == AudioRecord.STATE_INITIALIZED) { "The microphone is busy" }
                mic.startRecording()
                val buffer = ByteArray(CHUNK)
                var total = 0L
                while (running && isActive && total < maxBytes) {
                    val read = mic.read(buffer, 0, buffer.size)
                    if (read <= 0) break
                    total += read
                    loudness.value = peak(buffer, read)
                    onChunk(buffer.copyOf(read))
                }
            } finally {
                running = false
                loudness.value = 0f
                runCatching { mic.stop() }
                mic.release()
            }
        }
    }

    companion object {
        const val RATE = 16_000
        const val CHUNK = 3_200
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

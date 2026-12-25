package com.hojayega.app.audio

import android.content.Context
import android.media.MediaPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/** Plays one spoken reply at a time. Cancel the caller to stop it early. */
class Player(private val context: Context) {
    private val loudness = MutableStateFlow<Float?>(null)
    /** Loudness of what is playing now, from 0 to 1, or null when silent. */
    val level: StateFlow<Float?> = loudness

    /** Returns when the reply has finished playing. */
    suspend fun play(wav: ByteArray): Unit = withContext(Dispatchers.IO) {
        val file = File(context.cacheDir, "reply.wav").apply { writeBytes(wav) }
        val levels = envelope(wav)
        val player = MediaPlayer()
        try {
            player.setDataSource(file.path)
            player.prepare()
            player.start()
            while (player.isPlaying) {
                loudness.value = levels.getOrElse(player.currentPosition / STEP_MS) { 0f }
                delay(STEP_MS.toLong())
            }
        } finally {
            loudness.value = null
            player.release()
        }
    }

    companion object {
        const val STEP_MS = 40

        /** The loudest sample in each [STEP_MS] slice, scaled so the loudest slice is 1. Empty if this is not 16-bit PCM WAV. */
        fun envelope(wav: ByteArray): List<Float> {
            val data = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
            if (wav.size < 12 || String(wav, 0, 4) != "RIFF") return emptyList()
            var at = 12
            var bytesPerSecond = 0
            while (at + 8 <= wav.size) {
                val name = String(wav, at, 4)
                val size = data.getInt(at + 4)
                val body = at + 8
                if (name == "fmt " && body + 16 <= wav.size) {
                    if (data.getShort(body + 14).toInt() != 16) return emptyList()
                    bytesPerSecond = data.getInt(body + 8)
                }
                if (name == "data") {
                    val slice = bytesPerSecond * STEP_MS / 1000 / 2 * 2
                    if (slice <= 0) return emptyList()
                    // A streamed WAV can carry a wrong length, so the end of the file is the real limit.
                    val end = if (size in 0..wav.size - body) body + size else wav.size
                    val peaks = (body until end step slice).map { start ->
                        (start until minOf(start + slice, end) - 1 step 2).maxOfOrNull { abs(data.getShort(it).toInt()) } ?: 0
                    }
                    val top = peaks.maxOrNull() ?: 0
                    return peaks.map { if (top == 0) 0f else it.toFloat() / top }
                }
                if (size < 0) return emptyList()
                at = body + size + size % 2
            }
            return emptyList()
        }
    }
}

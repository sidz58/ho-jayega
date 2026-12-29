package com.hojayega.app.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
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

    /**
     * Plays 16-bit mono samples while the rest is still arriving, and returns when all of them have been played.
     * If [sound] fails part of the way, what did arrive is played before the failure is thrown.
     */
    suspend fun play(sound: Flow<ByteArray>, rate: Int): Unit = withContext(Dispatchers.IO) {
        val arriving = Channel<ByteArray>(Channel.UNLIMITED)
        val download = launch {
            try {
                sound.collect { arriving.send(it) }
                arriving.close()
            } catch (e: IOException) {
                arriving.close(e)
            }
        }
        val first = arriving.receiveCatching()
        var piece = first.getOrNull() ?: run {
            first.exceptionOrNull()?.let { throw it }
            return@withContext
        }

        val step = rate * STEP_MS / 1000 // samples
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(maxOf(AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT), step * 2 * 5))
            .build()
        try {
            val peaks = mutableListOf<Int>() // the loudest sample of each step
            var samples = 0
            fun measure(bytes: ByteArray) {
                val data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                while (data.hasRemaining()) {
                    val loud = abs(data.get().toInt())
                    if (samples++ % step == 0) peaks += loud else peaks[peaks.lastIndex] = maxOf(peaks.last(), loud)
                }
            }
            measure(piece)
            var at = 0
            var ended = false
            var failure: Throwable? = null
            var before = 0
            var stuck = 0
            track.play()
            while (true) {
                // Fill the speaker's buffer as far as it goes.
                while (true) {
                    if (at == piece.size) {
                        val next = arriving.tryReceive()
                        if (next.isSuccess) {
                            piece = next.getOrThrow()
                            measure(piece)
                        } else if (next.isClosed && !ended) {
                            ended = true
                            failure = next.exceptionOrNull()
                            piece = ByteArray(track.bufferCapacityInFrames * 2) // silence, which pushes the last words out
                        } else break
                        at = 0
                    }
                    val written = track.write(piece, at, piece.size - at, AudioTrack.WRITE_NON_BLOCKING)
                    check(written >= 0) { "The speaker stopped working ($written)" }
                    if (written == 0) break
                    at += written
                }
                val played = track.playbackHeadPosition
                if (ended) {
                    stuck = if (played == before) stuck + 1 else 0
                    if (played >= samples + rate / 10 || stuck > 2_000 / STEP_MS) break
                }
                before = played
                val top = peaks.maxOrNull() ?: 0
                loudness.value = if (top == 0) 0f else peaks.getOrElse(played / step) { 0 }.toFloat() / top
                delay(STEP_MS.toLong())
            }
            failure?.let { throw it }
        } finally {
            loudness.value = null
            download.cancel()
            track.pause() // so that stopping early is heard at once
            track.release()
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

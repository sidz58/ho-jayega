package com.hojayega.app.audio

import android.content.Context
import android.media.MediaPlayer
import java.io.File

/** Plays one spoken reply at a time. */
class Player(private val context: Context) {
    private var player: MediaPlayer? = null

    @Synchronized
    fun play(wav: ByteArray) {
        stop()
        val file = File(context.cacheDir, "reply.wav").apply { writeBytes(wav) }
        player = MediaPlayer().apply {
            setDataSource(file.path)
            prepare()
            start()
        }
    }

    @Synchronized
    fun stop() {
        player?.release()
        player = null
    }
}

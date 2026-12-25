package com.hojayega.app

import com.hojayega.app.audio.Player
import com.hojayega.app.audio.Recorder
import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerTest {
    /** 16 kHz, 16-bit: one slice is 1,280 bytes. */
    private fun slice(sample: Int) = ByteArray(1_280) { (if (it % 2 == 0) sample else sample shr 8).toByte() }

    @Test fun envelopeFollowsLoudness() =
        assertEquals(listOf(0f, 1f, 0.5f), Player.envelope(Recorder.wav(slice(0) + slice(-8_000) + slice(4_000))))

    @Test fun envelopeSurvivesOddFiles() {
        assertEquals(emptyList<Float>(), Player.envelope(ByteArray(3)))
        assertEquals(emptyList<Float>(), Player.envelope("not a wav file".toByteArray()))
        assertEquals(listOf(0f), Player.envelope(Recorder.wav(slice(0))))
        // Streamed files can claim a length of -1.
        val streamed = Recorder.wav(slice(100)).also { for (i in 40..43) it[i] = -1 }
        assertEquals(listOf(1f), Player.envelope(streamed))
    }
}

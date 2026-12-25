package com.hojayega.app

import com.hojayega.app.audio.Leveller
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class LevellerTest {
    private fun tone(volume: Float) = FloatArray(1_600) { volume * sin(it * 0.3f) }
    private fun peak(volume: Float) = Leveller().run { repeat(60) { level(tone(volume)) }; level(tone(volume)).max() }

    @Test fun nearAndFarVoicesEndUpEquallyLoud() {
        assertEquals(0.5f, peak(0.8f), 0.02f)
        assertEquals(0.5f, peak(0.02f), 0.02f)
    }

    @Test fun backgroundHissStaysQuiet() = assertTrue(peak(0.0005f) < 0.05f)
}

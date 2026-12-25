package com.hojayega.app.audio

import kotlin.math.abs

/** Makes a distant voice as loud as a near one. The gain follows the loudest recent sound, so words keep their shape. */
class Leveller {
    private var recentPeak = 0.05f

    fun level(samples: FloatArray): FloatArray {
        recentPeak = maxOf(samples.maxOfOrNull(::abs) ?: 0f, recentPeak * 0.93f, QUIETEST)
        val gain = 0.5f / recentPeak
        return FloatArray(samples.size) { (samples[it] * gain).coerceIn(-1f, 1f) }
    }

    /** Below this it is only background hiss, which should not be blown up to the level of speech. */
    private companion object { const val QUIETEST = 0.008f }
}

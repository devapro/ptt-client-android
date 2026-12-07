package com.github.devapro.pttdroid.audio

import kotlin.math.sqrt

internal object FeedbackPcmLevel {
    fun sample(pcm: ByteArray, i: Int): Int =
        (((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 255)).toShort()).toInt()

    fun rms(pcm: ByteArray): Double {
        val n = pcm.size / 2
        if (n == 0) return 0.0
        var sum = 0.0
        for (i in 0 until n * 2 step 2) {
            val x = sample(pcm, i) / 32768.0
            sum += x * x
        }
        return sqrt(sum / n)
    }
}


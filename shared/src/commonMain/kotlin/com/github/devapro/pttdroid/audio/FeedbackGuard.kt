package com.github.devapro.pttdroid.audio

import kotlin.math.*

/** A conservative tonal-feedback detector, not a neural speech recognizer. PCM is 16 kHz. */
class FeedbackGuard(private val confirmFrames: Int = 3) {
    private var lastBin = -1
    private var count = 0
    private var muteFrames = 0
    private val real = DoubleArray(1024)
    private val imag = DoubleArray(1024)
    private val power = DoubleArray(512)

    /** True when a previously confirmed whistle is still being suppressed. */
    val suppressing: Boolean get() = muteFrames > 0

    data class Finding(val tonal: Boolean, val confirmed: Boolean, val hz: Double, val speechLike: Boolean)

    fun inspect(pcm: ByteArray): Finding {
        val n = minOf(pcm.size / 2, 1024)
        if (n < 128 || FeedbackPcmLevel.rms(pcm) < 0.001) {
            count = 0; lastBin = -1
            return Finding(false, false, 0.0, false)
        }
        real.fill(0.0)
        imag.fill(0.0)
        var mean = 0.0
        for (i in 0 until n) mean += FeedbackPcmLevel.sample(pcm, i * 2)
        mean /= n
        for (i in 0 until n) real[i] = (FeedbackPcmLevel.sample(pcm, i * 2) - mean) * (0.5 - 0.5 * cos(2 * PI * i / (n - 1)))
        var j = 0
        for (i in 1 until 1024) {
            var bit = 512
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { val t = real[i]; real[i] = real[j]; real[j] = t }
        }
        var len = 2
        while (len <= 1024) {
            val a = -2 * PI / len
            val wr = cos(a); val wi = sin(a)
            for (i in 0 until 1024 step len) {
                var r = 1.0; var q = 0.0
                for (k in 0 until len / 2) {
                    val u = i + k; val v = u + len / 2
                    val tr = r * real[v] - q * imag[v]; val ti = r * imag[v] + q * real[v]
                    real[v] = real[u] - tr; imag[v] = imag[u] - ti
                    real[u] += tr; imag[u] += ti
                    val nr = r * wr - q * wi; q = r * wi + q * wr; r = nr
                }
            }
            len *= 2
        }
        for (i in power.indices) power[i] = real[i] * real[i] + imag[i] * imag[i]
        val total = power.sum().coerceAtLeast(1.0)
        var best = 12
        for (i in 13..500) if (power[i] > power[best]) best = i
        fun peak(bin: Int): Double = (maxOf(1, bin - 2)..minOf(511, bin + 2)).sumOf { power[it] }
        val ratio = peak(best) / total
        val band = (7..240).sumOf { power[it] } / total
        // A clipped or distorted whistle has harmonics. Count energy around their peaks,
        // not just the fundamental; exclude low-pitched voiced speech from this extra rule.
        var harmonicEnergy = peak(best)
        if (best >= 32) {
            for (multiple in 2..5) {
                val bin = best * multiple
                if (bin >= 510) break
                val local = (bin - 2..bin + 2).maxByOrNull { power[it] } ?: bin
                harmonicEnergy += peak(local)
            }
        }
        val tonal = ratio >= 0.60 || (best >= 32 && ratio >= 0.25 && harmonicEnergy / total >= 0.82)
        count = if (tonal) { if (abs(best - lastBin) <= 3) (count + 1).coerceAtMost(confirmFrames) else 1 } else 0
        lastBin = if (tonal) best else -1
        return Finding(tonal, count >= confirmFrames, best * 16000.0 / 1024, band >= 0.38 && !tonal)
    }

    /**
     * Break the acoustic loop, rather than relying on a narrow notch that misses drifting
     * frequencies or harmonics. Suspect frames are attenuated by 18 dB immediately; a stable
     * tone is muted for at least 200 ms, even if the peak moves or briefly disappears.
     */
    fun suppress(pcm: ByteArray, finding: Finding): ByteArray {
        if (finding.confirmed) muteFrames = 5
        if (muteFrames > 0) {
            muteFrames--
            return ByteArray(pcm.size)
        }
        return if (finding.tonal) pcm.copyOf().also { out -> for (i in 0 until pcm.size - 1 step 2) { val v = (FeedbackPcmLevel.sample(pcm, i) * 0.125f).toInt(); out[i] = v.toByte(); out[i+1] = (v shr 8).toByte() } } else pcm
    }
}

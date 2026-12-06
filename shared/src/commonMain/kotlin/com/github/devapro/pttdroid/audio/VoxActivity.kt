package com.github.devapro.pttdroid.audio

import kotlin.math.pow

/** Threshold detector for 40 ms PCM frames. Two loud frames are required to start. */
class VoxActivity {
    private var loudFrames = 0
    var quietMs: Int = 0
        private set

    fun reset() { loudFrames = 0; quietMs = 0 }

    companion object {
        fun thresholdDb(sensitivity: Int): Double = -20.0 - 36.0 * sensitivity.coerceIn(0, 100) / 100.0
        fun sensitivityForDb(db: Float): Int = kotlin.math.round((-20.0 - db) * 100.0 / 36.0).toInt().coerceIn(0, 100)
    }

    fun observe(pcm: ByteArray, sensitivity: Int, transmitting: Boolean): Boolean {
        val threshold = 10.0.pow(thresholdDb(sensitivity) / 20.0)
        val loud = PcmLevel.rms(pcm) >= threshold * if (transmitting) 0.65 else 1.0
        if (loud) {
            loudFrames = (loudFrames + 1).coerceAtMost(2)
            quietMs = 0
        } else {
            loudFrames = 0
            quietMs = (quietMs + 40).coerceAtMost(10_000)
        }
        return loudFrames >= 2
    }
}

/**
 * Keep 400 ms before requesting the floor, then a bounded queue during the grant handshake.
 * Once granted, one frame is dequeued for every new capture frame (not a burst that would
 * overflow receivers' small playback queues).
 */
class VoxPreRoll {
    private val frames = ArrayDeque<ByteArray>()
    val delayMs: Int get() = frames.size * 40
    fun remember(frame: ByteArray) {
        frames.addLast(frame)
        while (frames.size > 10) frames.removeFirst()
    }
    fun queue(frame: ByteArray): Boolean {
        if (frames.size >= 40) return false
        frames.addLast(frame)
        return true
    }
    fun next(): ByteArray? = if (frames.isEmpty()) null else frames.removeFirst()
}

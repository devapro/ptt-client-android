package com.github.devapro.pttdroid.audio

import kotlin.test.*

class ReceiveAudioProcessorTest {
    private fun frame(amplitude: Int) = ByteArray(AudioConfig.FRAME_BYTES).also { out ->
        for (i in 0 until out.size step 2) {
            val s = if (i % 4 == 0) amplitude else -amplitude
            out[i] = s.toByte()
            out[i + 1] = (s shr 8).toByte()
        }
    }
    @Test fun weak_audio_is_amplified_without_mutating_the_recording() {
        val p = ReceiveAudioProcessor()
        val original = frame(300)
        val copy = original.copyOf()
        var result = original
        repeat(12) { result = p.process(original) }
        assertTrue(PcmLevel.rms(result) > PcmLevel.rms(original) * 8)
        assertContentEquals(copy, original)
    }
    @Test fun abrupt_loud_audio_after_quiet_audio_does_not_clip() {
        val p = ReceiveAudioProcessor()
        repeat(12) { p.process(frame(300)) }
        val loud = p.process(frame(32767))
        for (i in 0 until loud.size step 2) assertTrue(kotlin.math.abs(PcmLevel.sample(loud, i)) <= 27853)
    }
    @Test fun silence_is_silent_and_gate_does_not_boost_hiss() {
        val p = ReceiveAudioProcessor()
        assertTrue(p.process(frame(0)).all { it == 0.toByte() })
        assertTrue(PcmLevel.rms(p.process(frame(15))) == 0.0)
    }
}

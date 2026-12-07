package com.github.devapro.pttdroid.audio
import kotlin.math.*
import kotlin.test.*
class FeedbackGuardTest {
    @Test fun stable_tone_is_detected_and_attenuated() {
        val tone=ByteArray(AudioConfig.FRAME_BYTES)
        for (i in 0 until tone.size/2) {
            val v=(12000*sin(2*PI*1000*i/16000)).roundToInt()
            tone[2*i]=v.toByte(); tone[2*i+1]=(v shr 8).toByte()
        }
        val guard=FeedbackGuard()
        assertTrue(guard.inspect(tone).tonal)
        assertFalse(guard.inspect(tone).confirmed)
        var out=tone
        repeat(5) { val found=guard.inspect(tone); assertTrue(found.confirmed); out=guard.suppress(tone,found) }
        assertTrue(FeedbackPcmLevel.rms(out) < FeedbackPcmLevel.rms(tone)*0.25)
    }
    @Test fun distorted_whistle_is_attenuated_immediately_and_muted_when_stable() {
        val tone = ByteArray(AudioConfig.FRAME_BYTES)
        for (i in 0 until tone.size / 2) {
            val x = 2 * PI * 875 * i / 16000
            val v = (9000 * sin(x) + 6500 * sin(2*x) + 5000 * sin(3*x)).roundToInt()
            tone[2*i] = v.toByte(); tone[2*i+1] = (v shr 8).toByte()
        }
        val guard = FeedbackGuard()
        val first = guard.inspect(tone)
        assertTrue(first.tonal)
        assertTrue(FeedbackPcmLevel.rms(guard.suppress(tone, first)) < FeedbackPcmLevel.rms(tone) * 0.15)
        guard.suppress(tone, guard.inspect(tone))
        assertTrue(guard.suppress(tone, guard.inspect(tone)).all { it == 0.toByte() })
        val quiet = ByteArray(tone.size)
        guard.suppress(quiet, guard.inspect(quiet))
        assertTrue(guard.suppressing)
    }

    @Test fun configurable_confirmation_requires_eight_frames() {
        val tone = ByteArray(AudioConfig.FRAME_BYTES)
        for (i in 0 until tone.size / 2) {
            val v = (12000 * sin(2 * PI * 1000 * i / 16000)).roundToInt()
            tone[2*i] = v.toByte(); tone[2*i+1] = (v shr 8).toByte()
        }
        val guard = FeedbackGuard(confirmFrames = 8)
        repeat(7) { assertFalse(guard.inspect(tone).confirmed) }
        assertTrue(guard.inspect(tone).confirmed)
    }

}

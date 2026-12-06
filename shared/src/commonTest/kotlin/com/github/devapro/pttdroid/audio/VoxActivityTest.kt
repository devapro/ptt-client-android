package com.github.devapro.pttdroid.audio

import kotlin.test.*

class VoxActivityTest {
    private fun frame(amplitude: Int) = ByteArray(AudioConfig.FRAME_BYTES).also { out ->
        for (i in 0 until out.size step 2) {
            out[i] = amplitude.toByte()
            out[i + 1] = (amplitude shr 8).toByte()
        }
    }

    @Test fun requires_two_loud_frames_and_does_not_trigger_on_silence() {
        val detector = VoxActivity()
        assertFalse(detector.observe(frame(0), 65, false))
        assertFalse(detector.observe(frame(2000), 65, false))
        assertTrue(detector.observe(frame(2000), 65, false))
        assertFalse(detector.observe(frame(0), 65, true))
        assertEquals(40, detector.quietMs)
    }

    @Test fun sensitivity_changes_threshold() {
        val detector = VoxActivity()
        repeat(2) { assertFalse(detector.observe(frame(300), 0, false)) }
        assertFalse(detector.observe(frame(300), 100, false))
        assertTrue(detector.observe(frame(300), 100, false))
    }

    @Test fun pre_roll_preserves_order_and_is_bounded() {
        val buffer = VoxPreRoll()
        repeat(15) { buffer.remember(frame(it)) }
        assertEquals(400, buffer.delayMs)
        assertTrue(buffer.queue(frame(15)))
        assertEquals(5, PcmLevel.sample(buffer.next()!!, 0))
        assertEquals(400, buffer.delayMs)
        repeat(30) { assertTrue(buffer.queue(frame(100))) }
        assertFalse(buffer.queue(frame(100)))
    }
}

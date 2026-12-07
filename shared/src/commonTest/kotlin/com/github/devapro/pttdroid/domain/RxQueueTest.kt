package com.github.devapro.pttdroid.domain

import com.github.devapro.pttdroid.audio.AudioConfig
import kotlin.test.*

class RxQueueTest {
    private fun pcm(value: Int) = ByteArray(AudioConfig.FRAME_BYTES) { value.toByte() }
    private val a = RxSource(1, true)
    private val b = RxSource(2, false)
    private val sa = RxSpeaker(1, "Family", "A")
    private val sb = RxSpeaker(2, "Other", "B")

    @Test fun streams_first_and_queues_second_until_first_ends() {
        val records = mutableListOf<RxArchive>()
        val q = RxQueue({ 0L }, { records.add(it) })
        q.begin(a, "a", sa)
        q.audio(a, sa, pcm(1))
        q.begin(b, "b", sb)
        q.audio(b, sb, pcm(2))
        q.finish(b)
        assertEquals(1, q.waiting)
        assertEquals(sa, q.next()?.speaker)
        assertNull(q.next(), "do not interleave another channel while first holds floor")
        q.audio(a, sa, pcm(3))
        q.finish(a)
        assertEquals(3.toByte(), q.next()?.pcm?.first())
        assertEquals(sb, q.next()?.speaker)
        assertNull(q.next())
        assertFalse(q.busy)
        assertEquals(2, records.size)
    }

    @Test fun overflow_drops_oldest_unplayed_audio_but_archives_it() {
        val records = mutableListOf<RxArchive>()
        val q = RxQueue({ 0L }, { records.add(it) }, maxFrames = 2)
        q.begin(a, "a", sa)
        q.audio(a, sa, pcm(1)); q.audio(a, sa, pcm(2))
        q.begin(b, "b", sb)
        q.audio(b, sb, pcm(3))
        q.finish(a); q.finish(b)
        assertEquals(1, q.pendingFrames)
        assertEquals(sb, q.next()?.speaker)
        assertFalse(q.busy)
        assertEquals(2, records.first { it.speaker == sa }.frames.size)
    }

    @Test fun pause_leaves_remaining_frames_in_fifo() {
        val records = mutableListOf<RxArchive>()
        val q = RxQueue({ 0L }, { records.add(it) })
        q.begin(a, "a", sa)
        q.audio(a, sa, pcm(1)); q.audio(a, sa, pcm(2))
        assertEquals(1.toByte(), q.next()?.pcm?.first())
        // While playback is paused, only network input continues.
        q.begin(b, "b", sb); q.audio(b, sb, pcm(3)); q.finish(b)
        q.audio(a, sa, pcm(4)); q.finish(a)
        assertEquals(3, q.pendingFrames)
        assertEquals(2.toByte(), q.next()?.pcm?.first())
        assertEquals(4.toByte(), q.next()?.pcm?.first())
        assertEquals(3.toByte(), q.next()?.pcm?.first())
        assertFalse(q.busy)
    }

    @Test fun disconnect_keeps_partial_history() {
        val records = mutableListOf<RxArchive>()
        val q = RxQueue({ 0L }, { records.add(it) })
        q.begin(a, "a", sa); q.audio(a, sa, pcm(1))
        q.clear()
        assertFalse(q.busy)
        assertEquals(1, records.single().frames.size)
    }
}

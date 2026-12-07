package com.github.devapro.pttdroid.domain

import com.github.devapro.pttdroid.audio.AudioConfig

data class RxSpeaker(val channel: Int, val channelName: String, val sender: String?)
internal data class RxSource(val channel: Int, val primary: Boolean)
internal data class RxFrame(val speaker: RxSpeaker, val pcm: ByteArray)
internal data class RxArchive(val speaker: RxSpeaker, val startedAt: Long, val frames: List<ByteArray>)

/**
 * FIFO of transmissions (ordered by floor arrival, not completion). Only the head can play.
 * The five-minute cap limits unplayed PCM, not history. Dropped messages continue being
 * recorded. One long transmission is archived in bounded two-minute chunks.
 * All access is serialized by the owning coordinator's mutex.
 */
internal class RxQueue(
    private val now: () -> Long,
    private val archive: (RxArchive) -> Unit,
    private val maxFrames: Int = 7_500,
    private val archiveFrames: Int = 3_000,
) {
    private class Message(val speaker: RxSpeaker, val holder: String?, var started: Long) {
        val pending = ArrayDeque<ByteArray>()
        val recording = mutableListOf<ByteArray>()
        var ended = false
        var skipped = false
    }
    private val open = mutableMapOf<RxSource, Message>()
    private val fifo = ArrayDeque<Message>()
    private var buffered = 0

    val current: RxSpeaker? get() { prune(); return fifo.firstOrNull()?.speaker }
    val waiting: Int get() { prune(); return (fifo.size - 1).coerceAtLeast(0) }
    val busy: Boolean get() { prune(); return fifo.isNotEmpty() || open.isNotEmpty() }
    val pendingFrames: Int get() = buffered

    fun begin(source: RxSource, holder: String, speaker: RxSpeaker) {
        if (open[source]?.holder == holder) return
        finish(source)
        val message = Message(speaker, holder, now())
        open[source] = message
        fifo.addLast(message)
    }

    fun audio(source: RxSource, speaker: RxSpeaker, pcm: ByteArray) {
        if (pcm.size != AudioConfig.FRAME_BYTES) return
        val message = open[source] ?: Message(speaker, null, now()).also {
            open[source] = it
            fifo.addLast(it)
        }
        message.recording.add(pcm)
        if (message.recording.size >= archiveFrames) save(message)
        if (!message.skipped) {
            message.pending.addLast(pcm)
            buffered++
            while (buffered > maxFrames) {
                val oldest = fifo.firstOrNull { it.pending.isNotEmpty() } ?: break
                buffered -= oldest.pending.size
                oldest.pending.clear()
                oldest.skipped = true
                fifo.remove(oldest)
            }
        }
    }

    fun finish(source: RxSource) {
        val message = open.remove(source) ?: return
        message.ended = true
        save(message)
        prune()
    }

    private fun save(message: Message) {
        if (message.recording.isEmpty()) return
        archive(RxArchive(message.speaker, message.started, message.recording.toList()))
        message.recording.clear()
        message.started = now()
    }

    private fun prune() {
        while (fifo.firstOrNull()?.let { it.ended && it.pending.isEmpty() } == true) fifo.removeFirst()
    }

    fun next(): RxFrame? {
        prune()
        val message = fifo.firstOrNull() ?: return null
        val pcm = message.pending.removeFirstOrNull() ?: return null
        buffered--
        return RxFrame(message.speaker, pcm)
    }

    fun clear() {
        open.keys.toList().forEach(::finish)
        fifo.clear()
        buffered = 0
    }
}

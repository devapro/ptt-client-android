package com.github.devapro.pttdroid.domain

import com.github.devapro.pttdroid.PttLog
import com.github.devapro.pttdroid.audio.VoicePlayerContract
import com.github.devapro.pttdroid.data.settings.AppSettings
import com.github.devapro.pttdroid.history.HistoryStore
import com.github.devapro.pttdroid.history.VoiceRecord
import com.github.devapro.pttdroid.history.Wav
import com.github.devapro.pttdroid.network.ConnectionEvent
import com.github.devapro.pttdroid.network.KtorPttConnection
import com.github.devapro.pttdroid.network.PttEndpoint
import com.github.devapro.pttdroid.network.protocol.Floor
import com.github.devapro.pttdroid.network.protocol.Ping
import com.github.devapro.pttdroid.network.protocol.Welcome
import kotlin.random.Random
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class MultiRxState(
    val enabled: Boolean = false,
    val connected: Set<Int> = emptySet(),
    val current: RxSpeaker? = null,
    val waiting: Int = 0,
    val busy: Boolean = false,
)

/** Extra receive-only sockets, independent of the primary TX session. No extra microphone. */
class MultiRxCoordinator(
    private val player: VoicePlayerContract,
    private val history: HistoryStore,
    private val clock: UtcClock,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(MultiRxState())
    val state = _state.asStateFlow()
    private val running = MutableStateFlow<Run?>(null)
    private data class Monitor(val endpoint: PttEndpoint, val job: Job)

    private inner class Run(
        val canPlay: () -> Boolean,
        val onIncoming: () -> Unit,
    ) {
        val lock = Mutex()
        val queue = RxQueue(clock::nowMs, ::archive)
        val desired = MutableStateFlow<Set<Int>>(emptySet())
        var job: Job? = null
        fun publish() {
            if (running.value !== this) return
            _state.update { it.copy(current = queue.current, waiting = queue.waiting, busy = queue.busy) }
        }
        fun update(block: (MultiRxState) -> MultiRxState) {
            if (running.value === this) _state.update(block)
        }
        suspend fun end(source: RxSource) = lock.withLock {
            queue.finish(source); publish()
        }
        suspend fun floor(source: RxSource, floor: Floor) = lock.withLock {
            if (running.value !== this || !state.value.enabled ||
                (!source.primary && source.channel !in desired.value)) return@withLock
            if (floor.isSelf || floor.holderId == null) queue.finish(source)
            else {
                onIncoming()
                queue.begin(source, floor.holderId, speaker(source.channel, floor.holderName))
            }
            publish()
        }
        suspend fun audio(source: RxSource, pcm: ByteArray) = lock.withLock {
            if (running.value !== this || !state.value.enabled ||
                (!source.primary && source.channel !in desired.value)) return@withLock
            onIncoming()
            queue.audio(source, speaker(source.channel, null), pcm)
            publish()
        }
        fun speaker(id: Int, sender: String?) = RxSpeaker(
            id, "", sender,
        )
    }

    fun start(changes: Flow<AppSettings>, canPlay: () -> Boolean, onIncoming: () -> Unit) {
        if (running.value != null) return
        val run = Run(canPlay, onIncoming)
        if (!running.compareAndSet(null, run)) return
        run.job = scope.launch {
            coroutineScope {
                launch { playback(run) }
                val monitors = mutableMapOf<Int, Monitor>()
                changes.collect { cfg ->
                    val enabled = cfg.rxChannels.isNotEmpty()
                    val wanted = if (enabled) cfg.rxChannels.filter { id ->
                        id != cfg.channel && id in AppSettings.CHANNEL_RANGE
                    }.toSet() else emptySet()
                    run.desired.value = wanted
                    run.update { it.copy(enabled = enabled, connected = it.connected.intersect(wanted)) }
                    for ((id, monitor) in monitors.toMap()) {
                        if (id !in wanted || monitor.endpoint != cfg.copy(channel = id).endpoint()) {
                            monitor.job.cancelAndJoin()
                            monitors.remove(id)
                        }
                    }
                    if (!enabled) {
                        run.lock.withLock {
                            if (run.queue.busy) player.stop()
                            run.queue.clear()
                            run.publish()
                        }
                    }
                    for (id in wanted) if (id !in monitors) {
                        val channelSettings = cfg.copy(channel = id)
                        monitors[id] = Monitor(channelSettings.endpoint(), launch { monitor(run, channelSettings) })
                    }
                }
            }
        }
    }

    fun stop() {
        val run = running.getAndUpdate { null } ?: return
        run.job?.cancel()
        _state.value = MultiRxState()
        // Persist partial messages on explicit disconnect; never touch a new run's state.
        scope.launch { run.lock.withLock { run.queue.clear() } }
    }

    suspend fun primaryFloor(channel: Int, floor: Floor): Boolean {
        val run = running.value ?: return false
        if (!state.value.enabled) return false
        run.floor(RxSource(channel, true), floor)
        return true
    }
    suspend fun primaryAudio(channel: Int, pcm: ByteArray): Boolean {
        val run = running.value ?: return false
        if (!state.value.enabled) return false
        run.audio(RxSource(channel, true), pcm)
        return true
    }
    suspend fun finishPrimary(channel: Int) { running.value?.end(RxSource(channel, true)) }

    suspend fun pauseForTalk() {
        val run = running.value ?: return
        if (state.value.enabled) run.lock.withLock {
            if (running.value === run) player.stop()
        }
    }

    private suspend fun playback(run: Run) {
        while (currentCoroutineContext().isActive) {
            run.lock.withLock {
                if (running.value === run && state.value.enabled && run.canPlay() &&
                    run.queue.current != null && player.prepare()) {
                    run.queue.next()?.let { player.play(it.pcm) }
                    run.publish()
                }
            }
            delay(40)
        }
    }

    private suspend fun monitor(run: Run, cfg: AppSettings) {
        val id = cfg.channel
        val source = RxSource(id, false)
        val connection = KtorPttConnection()
        val backoff = ReconnectPolicy()
        try {
            while (currentCoroutineContext().isActive && id in run.desired.value) {
                val endpoint = cfg.endpoint()
                val heard = MutableStateFlow(0L)
                try {
                    coroutineScope {
                        val events = launch(start = CoroutineStart.UNDISPATCHED) {
                            connection.events.collect { event ->
                                heard.update { it + 1 }
                                when (event) {
                                    is ConnectionEvent.Connected -> {
                                        backoff.reset()
                                        run.update { it.copy(connected = it.connected + id) }
                                    }
                                    is ConnectionEvent.Disconnected -> {
                                        run.update { it.copy(connected = it.connected - id) }
                                        run.end(source)
                                    }
                                    is ConnectionEvent.Control -> when (val message = event.message) {
                                        is Floor -> run.floor(source, message)
                                        is Welcome -> Unit
                                        else -> Unit
                                    }
                                    is ConnectionEvent.Audio -> run.audio(source, event.pcm)
                                }
                            }
                        }
                        val watchdog = launch {
                            var previous = heard.value
                            var silent = 0
                            while (isActive) {
                                delay(5_000)
                                val current = heard.value
                                silent = if (previous == current) silent + 1 else 0
                                previous = current
                                if (silent >= 3) { connection.disconnect(); break }
                                connection.send(Ping)
                            }
                        }
                        try { connection.connect(endpoint) }
                        finally { events.cancel(); watchdog.cancel() }
                    }
                } finally {
                    withContext(NonCancellable) {
                        run.update { it.copy(connected = it.connected - id) }
                        run.end(source)
                    }
                }
                delay(backoff.nextDelayMs())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PttLog.w(e) { "RX monitor failed on channel $id" }
        } finally {
            connection.shutdown()
        }
    }

    private fun archive(record: RxArchive) {
        scope.launch {
            val pcm = ByteArray(record.frames.sumOf { it.size })
            var offset = 0
            for (frame in record.frames) { frame.copyInto(pcm, offset); offset += frame.size }
            val id = "rx-${record.startedAt}-${Random.nextInt(0x7FFFFFFF).toString(36)}"
            val speaker = record.speaker
            // Keep the existing on-disk schema readable by the pre-Multi-RX rollback build.
            val label = "CH " + speaker.channel.toString().padStart(2, '0') +
                (if (speaker.channelName.isBlank()) "" else " – " + speaker.channelName) +
                (speaker.sender?.let { " · $it" } ?: "")
            val item = VoiceRecord(id, "$id.wav", record.startedAt, clock.nowMs(),
                pcm.size * 1000L / 32_000L, pcm.size.toLong(), label)
            if (!history.addRecord(item, Wav.toWav(pcm))) PttLog.w { "Could not archive RX message $id" }
        }
    }
}

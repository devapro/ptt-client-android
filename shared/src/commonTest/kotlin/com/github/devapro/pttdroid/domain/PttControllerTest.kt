package com.github.devapro.pttdroid.domain

import com.github.devapro.pttdroid.network.ConnectionEvent
import com.github.devapro.pttdroid.network.PttConnection
import com.github.devapro.pttdroid.network.protocol.ClientMessage
import com.github.devapro.pttdroid.network.protocol.ErrorCodes
import com.github.devapro.pttdroid.network.protocol.Floor
import com.github.devapro.pttdroid.network.protocol.Peers
import com.github.devapro.pttdroid.network.protocol.Ping
import com.github.devapro.pttdroid.network.protocol.Pong
import com.github.devapro.pttdroid.network.protocol.ProtocolError
import com.github.devapro.pttdroid.network.protocol.TalkRelease
import com.github.devapro.pttdroid.network.protocol.TalkRequest
import com.github.devapro.pttdroid.network.protocol.Welcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import com.github.devapro.pttdroid.data.settings.AppSettings
import com.github.devapro.pttdroid.audio.AudioConfig
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest

/**
 * Exercises the floor state machine through a fake transport.
 *
 * The important property is that the microphone only opens once the SERVER grants the floor —
 * pressing PTT alone must not start transmitting.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PttControllerTest {

    private class FakeConnection : PttConnection {
        val sent = mutableListOf<ClientMessage>()
        val audioFrames = mutableListOf<ByteArray>()
        val inbound = MutableSharedFlow<ConnectionEvent>(extraBufferCapacity = 64)
        var connectCalls = 0
        var acceptsAudio = true

        /** False models a transport with no live session: control sends fail outright. */
        var acceptControls = true

        /** Rejects exactly this many subsequent `sendAudio` calls, then goes back to accepting —
         *  models a relay hiccup on the bip preamble that clears up before real audio starts. */
        var failNextAudioSends = 0
        val endpoints = mutableListOf<com.github.devapro.pttdroid.network.PttEndpoint>()

        override val events: Flow<ConnectionEvent> = inbound

        override suspend fun connect(endpoint: com.github.devapro.pttdroid.network.PttEndpoint) {
            connectCalls++
            endpoints += endpoint
            // Does not return: the real one suspends until the socket closes.
            kotlinx.coroutines.awaitCancellation()
        }

        override suspend fun disconnect() = Unit

        override suspend fun send(message: ClientMessage): Boolean {
            if (!acceptControls) return false
            sent += message
            return true
        }

        override suspend fun sendAudio(pcm: ByteArray): Boolean {
            if (!acceptsAudio) return false
            if (failNextAudioSends > 0) {
                failNextAudioSends--
                return false
            }
            audioFrames += pcm
            return true
        }
    }

    private class FakeRecorder : com.github.devapro.pttdroid.audio.VoiceRecorderContract {
        var started = 0
        var stopped = 0
        override val frames = kotlinx.coroutines.channels.Channel<ByteArray>(capacity = 8)
        override fun start() { started++ }
        override fun stop() { stopped++ }
        override fun release() = Unit
    }

    private class FakePlayer : com.github.devapro.pttdroid.audio.VoicePlayerContract {
        var prepared = 0
        var released = 0
        /** What the next [prepare] call reports — flip to false to simulate a setup failure. */
        var prepareSucceeds = true
        val played = mutableListOf<ByteArray>()
        // Not named `output`/`volume`: a public `var output` generates a `setOutput` with the
        // same JVM signature as the interface method it sits next to.
        var lastOutput: com.github.devapro.pttdroid.data.settings.AudioOutput? = null
        var lastVolume: Float? = null
        override fun prepare(): Boolean {
            prepared++
            return prepareSucceeds
        }
        override fun play(pcm: ByteArray) { played += pcm }
        override fun stop() = Unit
        override fun setOutput(output: com.github.devapro.pttdroid.data.settings.AudioOutput) {
            lastOutput = output
        }
        override fun setVolume(volume: Float) { lastVolume = volume }
        override fun release() { released++ }
    }

    /**
     * Foreground, so the history capture stays inert for the pre-existing floor-state tests;
     * the capture's own behaviour has its tests in history/.
     */
    private fun inertHistory(
        scope: TestScope,
        player: FakePlayer,
    ): Pair<com.github.devapro.pttdroid.history.BackgroundRecordCapture, com.github.devapro.pttdroid.history.HistoryPlayback> {
        val historyStore = com.github.devapro.pttdroid.history.FakeHistoryStore()
        return com.github.devapro.pttdroid.history.BackgroundRecordCapture(
            store = historyStore,
            clock = com.github.devapro.pttdroid.history.FakeClock(),
            isForeground = com.github.devapro.pttdroid.history.FakeForeground(true),
            scope = scope,
        ) to com.github.devapro.pttdroid.history.HistoryPlayback(
            player = player,
            store = historyStore,
            scope = scope,
        )
    }

    private fun harness(
        scope: TestScope,
        settings: com.github.devapro.pttdroid.data.settings.AppSettings =
            com.github.devapro.pttdroid.data.settings.AppSettings(),
        settingsProvider: suspend () -> com.github.devapro.pttdroid.data.settings.AppSettings = {
            settings
        },
        settingsChanges: Flow<AppSettings>? = null,
    ): Triple<PttController, FakeConnection, Pair<FakeRecorder, FakePlayer>> {
        val connection = FakeConnection()
        val recorder = FakeRecorder()
        val player = FakePlayer()
        val (historyCapture, historyPlayback) = inertHistory(scope, player)
        val controller = PttController(
            connection = connection,
            recorder = recorder,
            player = player,
            settingsProvider = settingsProvider,
            channelPersister = {},
            scope = scope,
            historyCapture = historyCapture,
            historyPlayback = historyPlayback,
            settingsChanges = settingsChanges,
        )
        return Triple(controller, connection, recorder to player)
    }

    private fun voxSpeechFrame() = ByteArray(AudioConfig.FRAME_BYTES).also { frame ->
        for (i in 0 until frame.size step 2) {
            frame[i] = 0x00
            frame[i + 1] = 0x10
        }
    }

    @Test
    fun `VOX waits for floor grant and turning it off releases the channel`() = runTest(UnconfinedTestDispatcher()) {
        val settings = MutableStateFlow(AppSettings(voxEnabled = true, broadcastStartBipEnabled = false))
        val (controller, connection, fakes) = harness(this, settings.value, settingsChanges = settings)
        try {
            controller.start()
            connection.inbound.emit(ConnectionEvent.Connected)
            connection.inbound.emit(ConnectionEvent.Control(Welcome("me", 1, 2)))
            advanceTimeBy(110)
            assertEquals(1, fakes.first.started)
            fakes.first.frames.send(voxSpeechFrame())
            fakes.first.frames.send(voxSpeechFrame())
            assertTrue(TalkRequest in connection.sent)
            assertTrue(connection.audioFrames.isEmpty(), "no audio before grant")
            connection.inbound.emit(ConnectionEvent.Control(Floor("me", "Me", isSelf = true)))
            fakes.first.frames.send(voxSpeechFrame())
            assertEquals(1, connection.audioFrames.size)
            assertEquals(1, fakes.first.started, "VOX keeps the same microphone session")
            settings.value = settings.value.copy(voxEnabled = false)
            assertTrue(TalkRelease in connection.sent)
            assertFalse(controller.state.value.isTransmitting)
            assertFalse(controller.state.value.voxListening)
        } finally { controller.shutdown() }
    }

    @Test
    fun `incoming playback blocks VOX and the loudspeaker tail cannot request a floor`() = runTest(UnconfinedTestDispatcher()) {
        val settings = MutableStateFlow(AppSettings(voxEnabled = true))
        val (controller, connection, fakes) = harness(this, settings.value, settingsChanges = settings)
        try {
            controller.start()
            connection.inbound.emit(ConnectionEvent.Connected)
            connection.inbound.emit(ConnectionEvent.Control(Welcome("me", 1, 2)))
            advanceTimeBy(110)
            fakes.first.frames.send(voxSpeechFrame())
            connection.inbound.emit(ConnectionEvent.Control(Floor("alice", "Alice", isSelf = false)))
            connection.inbound.emit(ConnectionEvent.Audio(voxSpeechFrame()))
            // Echo arriving in the currently pending microphone read is discarded.
            fakes.first.frames.send(voxSpeechFrame())
            advanceTimeBy(250)
            assertFalse(controller.state.value.voxListening)
            connection.inbound.emit(ConnectionEvent.Control(Floor(null, null, isSelf = false)))
            advanceTimeBy(300)
            fakes.first.frames.trySend(voxSpeechFrame())
            fakes.first.frames.trySend(voxSpeechFrame())
            assertFalse(TalkRequest in connection.sent)
            assertTrue(connection.audioFrames.isEmpty())
        } finally { controller.shutdown() }
    }

    @Test
    fun `the session dials the endpoint the settings describe`() = runTest(
        UnconfinedTestDispatcher(),
    ) {
        val pin = "FD0EFB7BD3BB639FA169910467D1C65C3302269A87C899C2F05DE933CB500689"
        val (controller, connection, _) = harness(
            this,
            com.github.devapro.pttdroid.data.settings.AppSettings(
                serverMode = com.github.devapro.pttdroid.data.settings.ServerMode.CUSTOM,
                customHost = "relay.example.com",
                customPort = 8443,
                channel = 4,
                useTls = true,
                certificateSha256 = pin,
                accessToken = "s3cret",
            ),
        )

        controller.start()

        val endpoint = connection.endpoints.single()
        assertTrue(endpoint.url.startsWith("wss://relay.example.com:8443/channel/4"))
        assertEquals(pin, endpoint.pinnedSha256)
        assertEquals("s3cret", endpoint.accessToken)

        controller.shutdown()
    }

    @Test
    fun `the stored route and level reach the player before any audio can`() = runTest(
        UnconfinedTestDispatcher(),
    ) {
        // The player is constructed with the defaults and never sees DataStore, so a preference
        // restored from a previous run only reaches it here — and it has to arrive before
        // `welcome` prepares the track, since on Android the route is baked into it.
        val (controller, _, devices) = harness(
            this,
            com.github.devapro.pttdroid.data.settings.AppSettings(
                audioOutput = com.github.devapro.pttdroid.data.settings.AudioOutput.EARPIECE,
                playbackVolume = 0.3f,
            ),
        )
        val player = devices.second

        controller.start()

        assertEquals(
            com.github.devapro.pttdroid.data.settings.AudioOutput.EARPIECE,
            player.lastOutput,
        )
        assertEquals(0.3f, player.lastVolume)
        assertEquals(0, player.prepared, "the track is prepared on welcome, not on connect")

        controller.shutdown()
    }

    @Test
    fun `an out-of-range stored volume is clamped rather than passed to the speaker`() = runTest(
        UnconfinedTestDispatcher(),
    ) {
        val (controller, _, devices) = harness(
            this,
            com.github.devapro.pttdroid.data.settings.AppSettings(playbackVolume = 4f),
        )

        controller.start()

        assertEquals(1f, devices.second.lastVolume)

        controller.shutdown()
    }

    @Test
    fun `changing the route or the level goes straight to the player`() = runTest(
        UnconfinedTestDispatcher(),
    ) {
        // Applied without waiting for a reconnect: the slider has to be audible while it moves.
        val (controller, _, devices) = harness(this)
        val player = devices.second

        controller.setAudioOutput(com.github.devapro.pttdroid.data.settings.AudioOutput.EARPIECE)
        controller.setPlaybackVolume(0.5f)

        assertEquals(
            com.github.devapro.pttdroid.data.settings.AudioOutput.EARPIECE,
            player.lastOutput,
        )
        assertEquals(0.5f, player.lastVolume)

        controller.shutdown()
    }

    @Test
    fun `a plaintext session carries no pin`() = runTest(UnconfinedTestDispatcher()) {
        val (controller, connection, _) = harness(
            this,
            com.github.devapro.pttdroid.data.settings.AppSettings(
                certificateSha256 = "FD0EFB7BD3BB639FA169910467D1C65C3302269A87C899C2F05DE933CB500689",
                // Test-local literal: this test is exercising the plaintext side of the
                // encrypted/plaintext split, not whatever scheme the shipped default uses.
                useTls = false,
            ),
        )

        controller.start()

        assertEquals("", connection.endpoints.single().pinnedSha256)

        controller.shutdown()
    }

    @Test
    fun `dismissing an error clears it without touching the session`() = runTest(
        UnconfinedTestDispatcher(),
    ) {
        val (controller, connection, _) = harness(this)
        controller.start()
        connection.inbound.emit(ConnectionEvent.Connected)
        connection.inbound.emit(ConnectionEvent.Control(Welcome("me", 1, 2)))
        connection.inbound.emit(
            ConnectionEvent.Control(ProtocolError(ErrorCodes.FLOOR_BUSY, "busy")),
        )
        assertEquals("busy", controller.state.value.lastError)

        controller.clearError()

        assertEquals(null, controller.state.value.lastError)
        assertTrue(controller.state.value.isConnected, "dismissing must not drop the session")

        controller.shutdown()
    }

    @Test
    fun `welcome moves the session to connected and prepares playback`() = runTest(
        UnconfinedTestDispatcher(),
    ) {
        val (controller, connection, fakes) = harness(this)
        controller.start()

        connection.inbound.emit(ConnectionEvent.Connected)
        connection.inbound.emit(
            ConnectionEvent.Control(Welcome(clientId = "me", channel = 5, peers = 2)),
        )

        val state = controller.state.value
        assertTrue(state.isConnected)
        assertEquals(5, state.channel)
        assertEquals(2, state.peers)
        assertEquals(1, fakes.second.prepared)

        controller.shutdown()
    }

    @Test
    fun `a failed playback setup reaches the user as an error`() = runTest(
        UnconfinedTestDispatcher(),
    ) {
        // The defect this exists for: prepare() used to return Unit, so a failed AudioTrack/line
        // setup was invisible outside a log line — the socket connected, welcome arrived, the UI
        // showed a normal "connected" state, and the user just heard nothing. See
        // docs/known-issues.md #38.
        val (controller, connection, fakes) = harness(this)
        fakes.second.prepareSucceeds = false
        controller.start()

        connection.inbound.emit(ConnectionEvent.Connected)
        connection.inbound.emit(ConnectionEvent.Control(Welcome("me", 1, 2)))

        assertEquals(1, fakes.second.prepared)
        // Matches PttController.PLAYBACK_UNAVAILABLE — kept as a literal here the same way
        // RELAY_SILENT's wording is asserted as a literal in the keepalive tests below, since the
        // constant itself is private to PttController.
        assertEquals("Audio playback is unavailable on this device", controller.state.value.lastError)
        assertTrue(controller.state.value.isConnected, "a broken speaker must not drop the session")

        controller.shutdown()
    }

    @Test
    fun `pressing ptt requests the floor but does not transmit yet`() = runTest(
        UnconfinedTestDispatcher(),
    ) {
        val (controller, connection, fakes) = harness(this)
        controller.start()
        connection.inbound.emit(ConnectionEvent.Connected)
        connection.inbound.emit(ConnectionEvent.Control(Welcome("me", 1, 2)))

        controller.requestTalk()

        assertTrue(connection.sent.contains(TalkRequest), "should have asked for the floor")
        assertFalse(controller.state.value.isTransmitting, "must not transmit before the grant")
        assertEquals(0, fakes.first.started, "microphone must stay closed")

        controller.shutdown()
    }

    @Test
    fun `floor grant starts transmitting`() = runTest(UnconfinedTestDispatcher()) {
        val (controller, connection, fakes) = harness(this)
        controller.start()
        connection.inbound.emit(ConnectionEvent.Connected)
        connection.inbound.emit(ConnectionEvent.Control(Welcome("me", 1, 2)))
        controller.requestTalk()

        connection.inbound.emit(
            ConnectionEvent.Control(Floor(holderId = "me", holderName = "Me", isSelf = true)),
        )

        assertTrue(controller.state.value.isTransmitting)
        assertEquals(1, fakes.first.started)

        controller.shutdown()
    }

    @Test
    fun `an accepted local grant sends audible bip frames before microphone audio`() = runTest(
        UnconfinedTestDispatcher(),
    ) {
        val (controller, connection, fakes) = harness(this)
        val microphoneFrame = ByteArray(com.github.devapro.pttdroid.audio.AudioConfig.FRAME_BYTES) {
            0x2a
        }
        fakes.first.frames.trySend(microphoneFrame)
        controller.start()
        connection.inbound.emit(ConnectionEvent.Connected)
        connection.inbound.emit(ConnectionEvent.Control(Welcome("me", 1, 2)))
        controller.requestTalk()

        connection.inbound.emit(ConnectionEvent.Control(Floor("me", "Me", isSelf = true)))

        assertEquals(1, fakes.first.started)
        assertEquals(3, connection.audioFrames.size)
        val bipFrames = connection.audioFrames.take(2)
        assertTrue(
            bipFrames.all {
                it.size == com.github.devapro.pttdroid.audio.AudioConfig.FRAME_BYTES &&
                    it.size % com.github.devapro.pttdroid.audio.AudioConfig.BYTES_PER_SAMPLE == 0
            },
            "the injected signal must be complete PCM16LE frames",
        )
        assertTrue(bipFrames.any { frame -> frame.any { sampleByte -> sampleByte != 0.toByte() } })
        assertTrue(connection.audioFrames[2].contentEquals(microphoneFrame))

        controller.shutdown()
    }

    @Test
    fun `disabled broadcast bip forwards microphone audio without an injected prefix`() = runTest(
        UnconfinedTestDispatcher(),
    ) {
        val (controller, connection, fakes) = harness(
            this,
            com.github.devapro.pttdroid.data.settings.AppSettings(broadcastStartBipEnabled = false),
        )
        val microphoneFrame = ByteArray(com.github.devapro.pttdroid.audio.AudioConfig.FRAME_BYTES) {
            0x2a
        }
        fakes.first.frames.trySend(microphoneFrame)
        controller.start()
        connection.inbound.emit(ConnectionEvent.Connected)
        connection.inbound.emit(ConnectionEvent.Control(Welcome("me", 1, 2)))
        controller.requestTalk()

        connection.inbound.emit(ConnectionEvent.Control(Floor("me", "Me", isSelf = true)))

        assertEquals(1, fakes.first.started)
        assertEquals(1, connection.audioFrames.size)
        assertTrue(connection.audioFrames.single().contentEquals(microphoneFrame))

        controller.shutdown()
    }

    @Test
    fun `a failed bip preamble does not strand the transmission`() = runTest(
        UnconfinedTestDispatcher(),
    ) {
        // The regression this guards: a rejected bip frame used to return out of the whole
        // coroutine before recorder.start() ran, leaving the server-granted floor open with the
        // microphone never opened — every listener heard silence and nothing on the talker's side
        // showed an error. See docs/known-issues.md #39.
        val (controller, connection, fakes) = harness(this)
        val microphoneFrame = ByteArray(com.github.devapro.pttdroid.audio.AudioConfig.FRAME_BYTES) {
            0x2a
        }
        fakes.first.frames.trySend(microphoneFrame)
        // The first bip frame fails, which stops the bip loop right there (the second frame is
        // never attempted) — so one failure credit is exactly enough to prove real audio still
        // gets through afterwards.
        connection.failNextAudioSends = 1
        controller.start()
        connection.inbound.emit(ConnectionEvent.Connected)
        connection.inbound.emit(ConnectionEvent.Control(Welcome("me", 1, 2)))
        controller.requestTalk()

        connection.inbound.emit(ConnectionEvent.Control(Floor("me", "Me", isSelf = true)))

        assertEquals(1, fakes.first.started, "the microphone must open even though the bip failed")
        assertEquals(1, connection.audioFrames.size, "only the real frame got through, no bip")
        assertTrue(connection.audioFrames.single().contentEquals(microphoneFrame))

        controller.shutdown()
    }

    @Test
    fun `a repeated local grant injects the bip only once`() = runTest(UnconfinedTestDispatcher()) {
        val (controller, connection, fakes) = harness(this)
        controller.start()
        connection.inbound.emit(ConnectionEvent.Connected)
        connection.inbound.emit(ConnectionEvent.Control(Welcome("me", 1, 2)))
        controller.requestTalk()

        connection.inbound.emit(ConnectionEvent.Control(Floor("me", "Me", isSelf = true)))
        connection.inbound.emit(ConnectionEvent.Control(Floor("me", "Me", isSelf = true)))

        assertEquals(1, fakes.first.started)
        assertEquals(2, connection.audioFrames.size)

        controller.shutdown()
    }

    @Test
    fun `a self grant after releasing a pending request does not inject a bip`() = runTest(
        UnconfinedTestDispatcher(),
    ) {
        val (controller, connection, fakes) = harness(this)
        controller.start()
        connection.inbound.emit(ConnectionEvent.Connected)
        connection.inbound.emit(ConnectionEvent.Control(Welcome("me", 1, 2)))
        controller.requestTalk()
        controller.releaseTalk()

        connection.inbound.emit(ConnectionEvent.Control(Floor("me", "Me", isSelf = true)))

        assertTrue(connection.audioFrames.isEmpty())
        assertEquals(0, fakes.first.started)

        controller.shutdown()
    }

    @Test
    fun `a cancelled pending audio job does not inject a bip or open the recorder`() = runTest(
        UnconfinedTestDispatcher(),
    ) {
        val settingsForBip = CompletableDeferred<com.github.devapro.pttdroid.data.settings.AppSettings>()
        var settingsReads = 0
        val (controller, connection, fakes) = harness(
            this,
            settingsProvider = {
                if (settingsReads++ == 0) {
                    com.github.devapro.pttdroid.data.settings.AppSettings()
                } else {
                    settingsForBip.await()
                }
            },
        )
        controller.start()
        connection.inbound.emit(ConnectionEvent.Connected)
        connection.inbound.emit(ConnectionEvent.Control(Welcome("me", 1, 2)))
        controller.requestTalk()
        connection.inbound.emit(ConnectionEvent.Control(Floor("me", "Me", isSelf = true)))

        controller.releaseTalk()
        settingsForBip.complete(com.github.devapro.pttdroid.data.settings.AppSettings())

        assertTrue(connection.audioFrames.isEmpty())
        assertEquals(0, fakes.first.started)

        controller.shutdown()
    }

    @Test
    fun `a transport that rejects every send still opens the microphone`() = runTest(
        UnconfinedTestDispatcher(),
    ) {
        // The microphone opening unconditionally (see the bip fix, docs/known-issues.md #39) is
        // deliberate even when the transport is completely dead: the real audio loop is what
        // discovers that and stops (no frames get through), not a decision made ahead of time by
        // skipping recorder.start(). The floor is granted either way, and stranding it with the
        // mic still closed is the worse failure mode.
        val (controller, connection, fakes) = harness(this)
        connection.acceptsAudio = false
        controller.start()
        connection.inbound.emit(ConnectionEvent.Connected)
        connection.inbound.emit(ConnectionEvent.Control(Welcome("me", 1, 2)))
        controller.requestTalk()

        connection.inbound.emit(ConnectionEvent.Control(Floor("me", "Me", isSelf = true)))

        assertTrue(connection.audioFrames.isEmpty(), "nothing could get through a dead transport")
        assertEquals(1, fakes.first.started)

        controller.shutdown()
    }


    @Test
    fun `unrelated control events do not inject a bip`() = runTest(UnconfinedTestDispatcher()) {
        val (controller, connection, fakes) = harness(this)
        controller.start()
        connection.inbound.emit(ConnectionEvent.Connected)
        connection.inbound.emit(ConnectionEvent.Control(Welcome("me", 1, 2)))

        connection.inbound.emit(ConnectionEvent.Control(Peers(3)))
        connection.inbound.emit(ConnectionEvent.Control(Pong))

        assertTrue(connection.audioFrames.isEmpty())
        assertEquals(0, fakes.first.started)

        controller.shutdown()
    }


    @Test
    fun `a denied request does not inject a bip`() = runTest(UnconfinedTestDispatcher()) {
        val (controller, connection, fakes) = harness(this)
        controller.start()
        connection.inbound.emit(ConnectionEvent.Connected)
        connection.inbound.emit(ConnectionEvent.Control(Welcome("me", 1, 2)))
        controller.requestTalk()

        connection.inbound.emit(
            ConnectionEvent.Control(ProtocolError(ErrorCodes.FLOOR_BUSY, "busy")),
        )

        assertTrue(connection.audioFrames.isEmpty())
        assertEquals(0, fakes.first.started)

        controller.shutdown()
    }

    @Test
    fun `a self grant after disconnection does not inject a bip`() = runTest(
        UnconfinedTestDispatcher(),
    ) {
        val (controller, connection, fakes) = harness(this)
        controller.start()
        connection.inbound.emit(ConnectionEvent.Connected)
        connection.inbound.emit(ConnectionEvent.Control(Welcome("me", 1, 2)))
        controller.requestTalk()
        connection.inbound.emit(ConnectionEvent.Disconnected("network lost"))

        connection.inbound.emit(ConnectionEvent.Control(Floor("me", "Me", isSelf = true)))

        assertTrue(connection.audioFrames.isEmpty())
        assertEquals(0, fakes.first.started)

        controller.shutdown()
    }


    @Test
    fun `floor_busy clears the pending request and does not transmit`() = runTest(
        UnconfinedTestDispatcher(),
    ) {
        val (controller, connection, fakes) = harness(this)
        controller.start()
        connection.inbound.emit(ConnectionEvent.Connected)
        connection.inbound.emit(ConnectionEvent.Control(Welcome("me", 1, 2)))
        controller.requestTalk()

        connection.inbound.emit(
            ConnectionEvent.Control(ProtocolError(ErrorCodes.FLOOR_BUSY, "busy")),
        )

        val state = controller.state.value
        assertFalse(state.isTransmitting)
        assertFalse(state.isRequestingFloor)
        assertEquals(0, fakes.first.started)

        controller.shutdown()
    }

    @Test
    fun `another user holding the floor blocks talking and marks receiving`() = runTest(
        UnconfinedTestDispatcher(),
    ) {
        val (controller, connection, _) = harness(this)
        controller.start()
        connection.inbound.emit(ConnectionEvent.Connected)
        connection.inbound.emit(ConnectionEvent.Control(Welcome("me", 1, 2)))

        connection.inbound.emit(
            ConnectionEvent.Control(Floor(holderId = "other", holderName = "Bob", isSelf = false)),
        )

        val state = controller.state.value
        assertTrue(state.isFloorHeldByOther)
        assertTrue(state.isReceiving)
        assertFalse(state.canTalk, "PTT must be disabled while someone else talks")
        assertEquals("Bob", state.floorHolderName)

        controller.shutdown()
    }

    @Test
    fun `releasing sends talk_release and stops the microphone`() = runTest(
        UnconfinedTestDispatcher(),
    ) {
        val (controller, connection, fakes) = harness(this)
        controller.start()
        connection.inbound.emit(ConnectionEvent.Connected)
        connection.inbound.emit(ConnectionEvent.Control(Welcome("me", 1, 2)))
        controller.requestTalk()
        connection.inbound.emit(ConnectionEvent.Control(Floor("me", "Me", true)))

        controller.releaseTalk()

        assertTrue(connection.sent.contains(TalkRelease))
        assertFalse(controller.state.value.isTransmitting)
        assertTrue(fakes.first.stopped > 0)

        controller.shutdown()
    }

    @Test
    fun `incoming audio reaches the player`() = runTest(UnconfinedTestDispatcher()) {
        val (controller, connection, fakes) = harness(this)
        controller.start()
        connection.inbound.emit(ConnectionEvent.Connected)
        connection.inbound.emit(ConnectionEvent.Control(Welcome("me", 1, 2)))

        connection.inbound.emit(ConnectionEvent.Audio(byteArrayOf(1, 2, 3, 4)))

        assertEquals(1, fakes.second.played.size)

        controller.shutdown()
    }

    @Test
    fun `disconnect resets transmission and floor state`() = runTest(UnconfinedTestDispatcher()) {
        val (controller, connection, _) = harness(this)
        controller.start()
        connection.inbound.emit(ConnectionEvent.Connected)
        connection.inbound.emit(ConnectionEvent.Control(Welcome("me", 1, 2)))
        controller.requestTalk()
        connection.inbound.emit(ConnectionEvent.Control(Floor("me", "Me", true)))
        assertTrue(controller.state.value.isTransmitting)

        connection.inbound.emit(ConnectionEvent.Disconnected("network lost"))

        val state = controller.state.value
        assertFalse(state.isConnected)
        assertFalse(state.isTransmitting)
        assertFalse(state.isFloorHeldByOther)
        assertFalse(state.canTalk, "PTT must be disabled while offline")

        controller.shutdown()
    }

    @Test
    fun `peers updates are reflected`() = runTest(UnconfinedTestDispatcher()) {
        val (controller, connection, _) = harness(this)
        controller.start()
        connection.inbound.emit(ConnectionEvent.Connected)
        connection.inbound.emit(ConnectionEvent.Control(Welcome("me", 1, 1)))

        connection.inbound.emit(ConnectionEvent.Control(Peers(4)))

        assertEquals(4, controller.state.value.peers)
        controller.shutdown()
    }

    // --- edge cases: things that must NOT happen ------------------------------------------

    @Test
    fun `pressing ptt while disconnected sends nothing`() = runTest(UnconfinedTestDispatcher()) {
        val (controller, connection, fakes) = harness(this)
        controller.start()
        // No Connected, no Welcome — the socket is still coming up.

        controller.requestTalk()

        assertTrue(connection.sent.isEmpty(), "must not talk into a dead socket")
        assertFalse(controller.state.value.isRequestingFloor)
        assertEquals(0, fakes.first.started)

        controller.shutdown()
    }

    @Test
    fun `pressing ptt while someone else holds the floor sends nothing`() = runTest(
        UnconfinedTestDispatcher(),
    ) {
        val (controller, connection, fakes) = harness(this)
        controller.start()
        connection.inbound.emit(ConnectionEvent.Connected)
        connection.inbound.emit(ConnectionEvent.Control(Welcome("me", 1, 2)))
        connection.inbound.emit(ConnectionEvent.Control(Floor("other", "Bob", isSelf = false)))

        controller.requestTalk()

        assertFalse(connection.sent.contains(TalkRequest), "must not talk over the floor holder")
        assertEquals(0, fakes.first.started)

        controller.shutdown()
    }

    @Test
    fun `a second press while a request is pending does not send a second request`() = runTest(
        UnconfinedTestDispatcher(),
    ) {
        val (controller, connection, _) = harness(this)
        controller.start()
        connection.inbound.emit(ConnectionEvent.Connected)
        connection.inbound.emit(ConnectionEvent.Control(Welcome("me", 1, 2)))

        controller.requestTalk()
        controller.requestTalk()
        controller.requestTalk()

        assertEquals(1, connection.sent.count { it == TalkRequest })
        controller.shutdown()
    }

    @Test
    fun `pressing again while already transmitting does not re-request`() = runTest(
        UnconfinedTestDispatcher(),
    ) {
        val (controller, connection, fakes) = harness(this)
        controller.start()
        connection.inbound.emit(ConnectionEvent.Connected)
        connection.inbound.emit(ConnectionEvent.Control(Welcome("me", 1, 2)))
        controller.requestTalk()
        connection.inbound.emit(ConnectionEvent.Control(Floor("me", "Me", isSelf = true)))

        controller.requestTalk()

        assertEquals(1, connection.sent.count { it == TalkRequest })
        assertEquals(1, fakes.first.started, "the microphone must not be opened twice")
        controller.shutdown()
    }

    @Test
    fun `releasing when we never held the floor sends nothing`() = runTest(
        UnconfinedTestDispatcher(),
    ) {
        val (controller, connection, _) = harness(this)
        controller.start()
        connection.inbound.emit(ConnectionEvent.Connected)
        connection.inbound.emit(ConnectionEvent.Control(Welcome("me", 1, 2)))

        controller.releaseTalk()

        assertFalse(connection.sent.contains(TalkRelease))
        controller.shutdown()
    }

    @Test
    fun `the floor going to someone else clears our pending request`() = runTest(
        UnconfinedTestDispatcher(),
    ) {
        // We pressed, and the answer that came back was somebody else's grant. Without clearing
        // the pending flag the UI would sit on WAIT until the next state change.
        val (controller, connection, fakes) = harness(this)
        controller.start()
        connection.inbound.emit(ConnectionEvent.Connected)
        connection.inbound.emit(ConnectionEvent.Control(Welcome("me", 1, 2)))
        controller.requestTalk()
        assertTrue(controller.state.value.isRequestingFloor)

        connection.inbound.emit(ConnectionEvent.Control(Floor("other", "Bob", isSelf = false)))

        val state = controller.state.value
        assertFalse(state.isRequestingFloor)
        assertFalse(state.isTransmitting)
        assertTrue(state.isFloorHeldByOther)
        assertEquals(0, fakes.first.started)

        controller.shutdown()
    }

    @Test
    fun `the floor being released by its holder reopens the channel`() = runTest(
        UnconfinedTestDispatcher(),
    ) {
        val (controller, connection, _) = harness(this)
        controller.start()
        connection.inbound.emit(ConnectionEvent.Connected)
        connection.inbound.emit(ConnectionEvent.Control(Welcome("me", 1, 2)))
        connection.inbound.emit(ConnectionEvent.Control(Floor("other", "Bob", isSelf = false)))

        connection.inbound.emit(ConnectionEvent.Control(Floor(null, null, isSelf = false)))

        val state = controller.state.value
        assertFalse(state.isFloorHeldByOther)
        assertTrue(state.canTalk, "the channel must become usable again")
        controller.shutdown()
    }

    @Test
    fun `toggle talk requests then releases`() = runTest(UnconfinedTestDispatcher()) {
        // The notification action and the widget are toggles, not holds — they share this path.
        val (controller, connection, _) = harness(this)
        controller.start()
        connection.inbound.emit(ConnectionEvent.Connected)
        connection.inbound.emit(ConnectionEvent.Control(Welcome("me", 1, 2)))

        controller.toggleTalk()
        connection.inbound.emit(ConnectionEvent.Control(Floor("me", "Me", isSelf = true)))
        assertTrue(controller.state.value.isTransmitting)

        controller.toggleTalk()

        assertTrue(connection.sent.contains(TalkRelease))
        assertFalse(controller.state.value.isTransmitting)
        controller.shutdown()
    }

    @Test
    fun `losing the socket mid-transmission closes the microphone`() = runTest(
        UnconfinedTestDispatcher(),
    ) {
        val (controller, connection, fakes) = harness(this)
        controller.start()
        connection.inbound.emit(ConnectionEvent.Connected)
        connection.inbound.emit(ConnectionEvent.Control(Welcome("me", 1, 2)))
        controller.requestTalk()
        connection.inbound.emit(ConnectionEvent.Control(Floor("me", "Me", isSelf = true)))
        assertEquals(1, fakes.first.started)

        connection.inbound.emit(ConnectionEvent.Disconnected("network lost"))

        assertTrue(fakes.first.stopped > 0, "the recorder must be stopped, not left running")
        assertFalse(controller.state.value.isTransmitting)
        controller.shutdown()
    }

    @Test
    fun `setChannel clamps out of range values and persists them`() = runTest(
        UnconfinedTestDispatcher(),
    ) {
        val persisted = mutableListOf<Int>()
        val connection = FakeConnection()
        val recorder = FakeRecorder()
        val player = FakePlayer()
        val (historyCapture, historyPlayback) = inertHistory(this, player)
        val controller = PttController(
            connection = connection,
            recorder = recorder,
            player = player,
            settingsProvider = { com.github.devapro.pttdroid.data.settings.AppSettings() },
            channelPersister = { persisted += it },
            scope = this,
            historyCapture = historyCapture,
            historyPlayback = historyPlayback,
        )

        controller.setChannel(0)
        controller.setChannel(500)

        assertEquals(listOf(1, 99), persisted)
        controller.shutdown()
    }

    @Test
    fun `changing the channel persists before restart dials the restored channel`() = runTest(
        UnconfinedTestDispatcher(),
    ) {
        var storedChannel = com.github.devapro.pttdroid.data.settings.AppSettings.DEFAULT_CHANNEL
        val persisted = mutableListOf<Int>()
        val connection = FakeConnection()
        val player = FakePlayer()
        val (historyCapture, historyPlayback) = inertHistory(this, player)
        val controller = PttController(
            connection = connection,
            recorder = FakeRecorder(),
            player = player,
            settingsProvider = {
                com.github.devapro.pttdroid.data.settings.AppSettings(channel = storedChannel)
            },
            channelPersister = { channel ->
                persisted += channel
                storedChannel = channel
            },
            scope = this,
            historyCapture = historyCapture,
            historyPlayback = historyPlayback,
        )

        controller.start()
        controller.setChannel(7)

        assertEquals(listOf(7), persisted)
        assertEquals(2, connection.connectCalls, "the selected channel must restart the session")
        assertTrue(connection.endpoints[0].url.contains("/channel/1?"))
        assertTrue(connection.endpoints[1].url.contains("/channel/7?"))

        controller.shutdown()
    }

    @Test
    fun `a successful connect clears the error from the previous failure`() = runTest(
        UnconfinedTestDispatcher(),
    ) {
        val (controller, connection, _) = harness(this)
        controller.start()
        connection.inbound.emit(ConnectionEvent.Disconnected("connection refused"))
        assertEquals("connection refused", controller.state.value.lastError)

        connection.inbound.emit(ConnectionEvent.Connected)

        assertEquals(null, controller.state.value.lastError)
        controller.shutdown()
    }

    @Test
    fun `audio arriving before the welcome is still played`() = runTest(
        UnconfinedTestDispatcher(),
    ) {
        // The relay can start forwarding before our own welcome is processed; dropping those
        // frames clips the start of the first transmission we ever hear.
        val (controller, connection, fakes) = harness(this)
        controller.start()
        connection.inbound.emit(ConnectionEvent.Connected)

        connection.inbound.emit(ConnectionEvent.Audio(byteArrayOf(9, 9)))

        assertEquals(1, fakes.second.played.size)
        controller.shutdown()
    }

    @Test
    fun `a socket gone silent is probed, then given up on`() = runTest(
        UnconfinedTestDispatcher(),
    ) {
        // The defect this exists for: a link that dies without a close frame leaves the read
        // loop waiting for a frame that will never come, and the app went on reporting
        // "connected" until the user pressed talk and the first write failed.
        val policy = KeepalivePolicy()
        val (controller, connection, _) = harness(this)
        controller.start()
        connection.inbound.emit(ConnectionEvent.Connected)

        advanceTimeBy(policy.intervalMs + 1)
        assertEquals(listOf<ClientMessage>(Ping), connection.sent, "one quiet interval earns a probe")

        advanceTimeBy(policy.intervalMs)
        assertEquals(listOf<ClientMessage>(Ping, Ping), connection.sent)
        assertEquals(1, connection.connectCalls, "not given up on yet")

        advanceTimeBy(policy.intervalMs)
        assertEquals(2, connection.connectCalls, "nothing came back at all: redial")
        assertFalse(controller.state.value.isConnected)
        assertEquals("The relay stopped responding", controller.state.value.lastError)

        controller.shutdown()
    }

    @Test
    fun `an answered probe puts the countdown back to zero`() = runTest(
        UnconfinedTestDispatcher(),
    ) {
        val policy = KeepalivePolicy()
        val (controller, connection, _) = harness(this)
        controller.start()
        connection.inbound.emit(ConnectionEvent.Connected)

        advanceTimeBy(policy.intervalMs + 1)
        assertEquals(listOf<ClientMessage>(Ping), connection.sent)
        connection.inbound.emit(ConnectionEvent.Control(Pong))

        advanceTimeBy(policy.timeoutMs)

        assertEquals(1, connection.connectCalls, "answered: the session is kept")
        assertTrue(controller.state.value.isConnected)
        controller.shutdown()
    }

    @Test
    fun `traffic on the channel is proof enough and earns no probe`() = runTest(
        UnconfinedTestDispatcher(),
    ) {
        // Audio says as much about the link as a pong does, and a busy channel should not be
        // paying for probes on top of the frames it is already carrying.
        val policy = KeepalivePolicy()
        val (controller, connection, _) = harness(this)
        controller.start()
        connection.inbound.emit(ConnectionEvent.Connected)

        repeat(6) {
            advanceTimeBy(policy.intervalMs - 1_000)
            connection.inbound.emit(ConnectionEvent.Audio(byteArrayOf(1, 2)))
        }

        assertTrue(connection.sent.isEmpty(), "a channel with audio on it is never probed")
        assertEquals(1, connection.connectCalls)
        controller.shutdown()
    }

    @Test
    fun `the watchdog stops with the socket it was watching`() = runTest(
        UnconfinedTestDispatcher(),
    ) {
        val (controller, connection, _) = harness(this)
        controller.start()
        connection.inbound.emit(ConnectionEvent.Connected)
        connection.inbound.emit(ConnectionEvent.Disconnected("closed"))

        advanceTimeBy(KeepalivePolicy().timeoutMs * 2)

        assertTrue(connection.sent.isEmpty(), "there is no socket left to probe")
        controller.shutdown()
    }

    @Test
    fun `a malformed_message answer proves the link without alarming anybody`() = runTest(
        UnconfinedTestDispatcher(),
    ) {
        // What a relay older than `ping` replies with. It is still an answer, so the link is
        // demonstrably alive; putting "Unparseable control message" on a banner would only
        // make a working setup look broken.
        val policy = KeepalivePolicy()
        val (controller, connection, _) = harness(this)
        controller.start()
        connection.inbound.emit(ConnectionEvent.Connected)

        advanceTimeBy(policy.intervalMs + 1)
        connection.inbound.emit(
            ConnectionEvent.Control(
                ProtocolError(ErrorCodes.MALFORMED_MESSAGE, "Unparseable control message"),
            ),
        )
        advanceTimeBy(policy.timeoutMs)

        assertEquals(1, connection.connectCalls, "an error is still an answer")
        assertEquals(null, controller.state.value.lastError)
        controller.shutdown()
    }

    // --- history wiring --------------------------------------------------------------------------

    /**
     * A controller over a shared store, with the capture switchable to the background — these
     * tests are about the *wiring*: that floor, audio and disconnect events really reach the
     * capture, and that replay really competes with the live channel. The capture and pump
     * behaviours themselves have their own suites in `history/`.
     */
    private class HistoryFixture(
        val controller: PttController,
        val connection: FakeConnection,
        val player: FakePlayer,
        val store: com.github.devapro.pttdroid.history.FakeHistoryStore,
    ) {
        /** A finished one-frame record already in the store, ready to be replayed. */
        suspend fun record(id: String = "r1"): com.github.devapro.pttdroid.history.VoiceRecord {
            val record = com.github.devapro.pttdroid.history.VoiceRecord(
                id = id,
                fileName = "$id.wav",
                startedAtMs = 0,
                endedAtMs = 1,
                durationMs = 40,
                sizeBytes = com.github.devapro.pttdroid.audio.AudioConfig.FRAME_BYTES.toLong(),
                senderName = "Alice",
            )
            store.addRecord(
                record,
                com.github.devapro.pttdroid.history.Wav.toWav(
                    ByteArray(3 * com.github.devapro.pttdroid.audio.AudioConfig.FRAME_BYTES),
                ),
            )
            return record
        }
    }

    private fun historyFixture(
        scope: TestScope,
        foreground: Boolean,
    ): HistoryFixture {
        val connection = FakeConnection()
        val player = FakePlayer()
        val store = com.github.devapro.pttdroid.history.FakeHistoryStore()
        val controller = PttController(
            connection = connection,
            recorder = FakeRecorder(),
            player = player,
            settingsProvider = { com.github.devapro.pttdroid.data.settings.AppSettings() },
            channelPersister = {},
            scope = scope,
            historyCapture = com.github.devapro.pttdroid.history.BackgroundRecordCapture(
                store = store,
                clock = com.github.devapro.pttdroid.history.FakeClock(),
                isForeground = com.github.devapro.pttdroid.history.FakeForeground(foreground),
                scope = scope,
            ),
            historyPlayback = com.github.devapro.pttdroid.history.HistoryPlayback(
                player = player,
                store = store,
                scope = scope,
            ),
        )
        return HistoryFixture(controller, connection, player, store)
    }

    private suspend fun HistoryFixture.connectAndMeet(
        vararg others: com.github.devapro.pttdroid.network.protocol.ServerMessage,
    ) {
        controller.start()
        connection.inbound.emit(ConnectionEvent.Connected)
        connection.inbound.emit(ConnectionEvent.Control(Welcome("me", 1, 2)))
        others.forEach { connection.inbound.emit(ConnectionEvent.Control(it)) }
    }

    @Test
    fun `a transmission the session hears reaches the history store`() = runTest(
        UnconfinedTestDispatcher(),
    ) {
        val fixture = historyFixture(this, foreground = false)
        fixture.connectAndMeet(Floor("alice", "Alice", isSelf = false))

        fixture.connection.inbound.emit(
            ConnectionEvent.Audio(ByteArray(com.github.devapro.pttdroid.audio.AudioConfig.FRAME_BYTES)),
        )
        fixture.connection.inbound.emit(ConnectionEvent.Control(Floor(null, null, isSelf = false)))

        val record = fixture.store.recordsNow().single()
        assertEquals("Alice", record.senderName)
        fixture.controller.shutdown()
    }

    @Test
    fun `a session that drops mid-record still saves what arrived`() = runTest(
        UnconfinedTestDispatcher(),
    ) {
        val fixture = historyFixture(this, foreground = false)
        fixture.connectAndMeet(Floor("alice", "Alice", isSelf = false))
        fixture.connection.inbound.emit(
            ConnectionEvent.Audio(ByteArray(com.github.devapro.pttdroid.audio.AudioConfig.FRAME_BYTES)),
        )

        fixture.connection.inbound.emit(ConnectionEvent.Disconnected("network lost"))

        assertEquals(1, fixture.store.recordsNow().size)
        fixture.controller.shutdown()
    }

    @Test
    fun `taking the floor drops the record just answered`() = runTest(
        UnconfinedTestDispatcher(),
    ) {
        val fixture = historyFixture(this, foreground = false)
        fixture.connectAndMeet(Floor("alice", "Alice", isSelf = false))
        fixture.connection.inbound.emit(
            ConnectionEvent.Audio(ByteArray(com.github.devapro.pttdroid.audio.AudioConfig.FRAME_BYTES)),
        )
        fixture.connection.inbound.emit(ConnectionEvent.Control(Floor(null, null, isSelf = false)))
        assertEquals(1, fixture.store.recordsNow().size)

        // The FakeClock never moves, so the record is by construction inside the 30 s window.
        fixture.controller.requestTalk()
        fixture.connection.inbound.emit(ConnectionEvent.Control(Floor("me", "Me", isSelf = true)))

        assertTrue(fixture.store.recordsNow().isEmpty())
        fixture.controller.shutdown()
    }

    @Test
    fun `live audio silences a history replay`() = runTest(
        UnconfinedTestDispatcher(),
    ) {
        val fixture = historyFixture(this, foreground = true)
        val record = fixture.record()
        // start() is what subscribes the event collector: without it the live Audio event below
        // would sit in the fake's buffer unheard, and the replay would die of old age instead.
        fixture.connectAndMeet()
        fixture.controller.playHistory(record)
        assertEquals("r1", fixture.controller.state.value.historyPlayingId)
        val framesAtStart = fixture.player.played.size

        fixture.connection.inbound.emit(
            ConnectionEvent.Audio(ByteArray(com.github.devapro.pttdroid.audio.AudioConfig.FRAME_BYTES) { 7 }),
        )
        advanceTimeBy(1_000)

        assertEquals(null, fixture.controller.state.value.historyPlayingId)
        assertEquals(
            framesAtStart + 1,
            fixture.player.played.size,
            "the replay stops dead; only the live frame follows",
        )
        assertTrue(
            fixture.player.played.last().all { it == 7.toByte() },
            "what reaches the speaker last is the live audio",
        )
        fixture.controller.shutdown()
    }

    @Test
    fun `a replay refuses to start while someone else holds the floor`() = runTest(
        UnconfinedTestDispatcher(),
    ) {
        val fixture = historyFixture(this, foreground = true)
        fixture.connectAndMeet(Floor("alice", "Alice", isSelf = false))
        val record = fixture.record()

        fixture.controller.playHistory(record)

        assertEquals(null, fixture.controller.state.value.historyPlayingId)
        // The session's own track is already prepared for the speaker's incoming audio — that
        // is not the replay starting; nothing has reached the speaker but the live stream could.
        assertEquals(0, fixture.player.played.size)
        fixture.controller.shutdown()
    }
}

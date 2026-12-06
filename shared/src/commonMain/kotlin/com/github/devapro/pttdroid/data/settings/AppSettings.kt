package com.github.devapro.pttdroid.data.settings

import com.github.devapro.pttdroid.network.PttEndpoint
import com.github.devapro.pttdroid.shared.generated.RelayDefaults
import io.ktor.http.encodeURLParameter

/**
 * User-configurable settings.
 *
 * The relay address used to be a hardcoded LAN address compiled into the socket class, which made
 * the app unusable on any other network. It is now a choice between the address the app ships with
 * and one the user types: [customHost] and [customPort] are what they typed, and [serverHost] and
 * [serverPort] are what the transport actually dials. Everything downstream reads the latter pair
 * and never has to know which mode is in force.
 */
data class AppSettings(
    val serverMode: ServerMode = ServerMode.DEFAULT,
    /** Kept even while [serverMode] is [ServerMode.DEFAULT], so switching back does not lose it. */
    val customHost: String = DEFAULT_HOST,
    val customPort: Int = DEFAULT_PORT,
    val channel: Int = DEFAULT_CHANNEL,
    val displayName: String = DEFAULT_NAME,
    val broadcastStartBipEnabled: Boolean = DEFAULT_BROADCAST_START_BIP_ENABLED,
    val floatingButtonEnabled: Boolean = false,
    /**
     * Volume keys (while the app is open) and a headset's media button (anywhere the session
     * runs) press and release the talk button. Off by default: it takes over the volume keys.
     */
    val hardwareButtonsEnabled: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val languageMode: LanguageMode = LanguageMode.SYSTEM,
    /** Run an on-device relay so no separate server is needed on a LAN. */
    val hostServerEnabled: Boolean = false,
    /** `wss://` instead of `ws://`. */
    val useTls: Boolean = DEFAULT_TLS,
    /**
     * SHA-256 fingerprint of the relay's certificate. Empty means "verify the normal way,
     * against the device's certificate authorities" — which is what a tunnel or a reverse
     * proxy with a real certificate needs. Non-empty pins one exact certificate, which is what
     * a self-signed relay needs.
     */
    val certificateSha256: String = "",
    /** Shared secret the relay requires, sent as a header. Empty when the relay is open. */
    val accessToken: String = "",
    /**
     * Where received audio comes out, and how loud. Not part of the settings form — they are
     * changed from the main screen, mid-conversation, and are written by their own setters (see
     * [SettingsRepository.setAudioOutput]/[SettingsRepository.setPlaybackVolume]) rather than by
     * [SettingsRepository.save], exactly like [floatingButtonX]/[floatingButtonY].
     */
    val audioOutput: AudioOutput = AudioOutput.DEFAULT,
    val playbackVolume: Float = DEFAULT_PLAYBACK_VOLUME,
    val floatingButtonX: Int = 0,
    val floatingButtonY: Int = 300,
    val voxEnabled: Boolean = false,
    val voxSensitivity: Int = 65,
    val voxHangMs: Int = 1000,
    val voxBackground: Boolean = false,
) {
    val serverHost: String get() = if (serverMode.isCustom) customHost.trim() else DEFAULT_HOST

    val serverPort: Int get() = if (serverMode.isCustom) customPort else DEFAULT_PORT

    val scheme: String get() = if (useTls) "wss" else "ws"

    /** The address as the user should see it, with no credentials in it. */
    fun displayUrl(): String = "$scheme://$serverHost:$serverPort/channel/$channel"

    fun webSocketUrl(): String =
        "$scheme://$serverHost:$serverPort/channel/$channel" +
            "?name=${encodeName(displayName)}&v=1"

    /** Everything the transport needs to open this connection, and nothing it does not. */
    fun endpoint(): PttEndpoint = PttEndpoint(
        url = webSocketUrl(),
        pinnedSha256 = if (useTls) CertificatePin.normalize(certificateSha256) else "",
        accessToken = accessToken.trim(),
    )

    companion object {
        /**
         * The address behind [ServerMode.DEFAULT], set at build time by `defaultRelay` in
         * `relay.properties` — a fork with its own relay changes that one line rather than
         * anything here, and a packaged build then arrives already pointing at it.
         *
         * What this repository ships is `ws://10.0.2.2:8000`: an Android emulator reaches a
         * server on the host machine at 10.0.2.2, since `localhost` inside an emulator is the
         * emulator itself. That is useful for development and reaches nothing on a real handset,
         * which is the honest state of things while there is no public relay to point at.
         */
        val DEFAULT_HOST: String = RelayDefaults.HOST
        val DEFAULT_PORT: Int = RelayDefaults.PORT

        /** Whether that address is `wss://`, and so whether a fresh install starts encrypted. */
        val DEFAULT_TLS: Boolean = RelayDefaults.TLS
        const val DEFAULT_CHANNEL: Int = 1
        const val DEFAULT_NAME: String = "Anon"
        const val DEFAULT_BROADCAST_START_BIP_ENABLED: Boolean = true

        /** Full gain: the level everything played before there was a control at all. */
        const val DEFAULT_PLAYBACK_VOLUME: Float = 1f

        val CHANNEL_RANGE: IntRange = 1..99
        val PORT_RANGE: IntRange = 1..65_535

        /** Linear, not decibels — every platform's gain API here takes a plain 0..1 factor. */
        val VOLUME_RANGE: ClosedFloatingPointRange<Float> = 0f..1f
        const val MAX_NAME_LENGTH: Int = 32

        /** Long enough for `openssl rand -base64 48`, which is more than anyone needs. */
        const val MAX_TOKEN_LENGTH: Int = 128

        fun clampChannel(value: Int): Int = value.coerceIn(CHANNEL_RANGE)

        /**
         * NaN is handled explicitly: `coerceIn` propagates it rather than clamping it, and a NaN
         * gain reaching `AudioTrack.setVolume` is an `IllegalArgumentException` on the audio path.
         */
        fun clampVolume(value: Float): Float =
            if (value.isNaN()) DEFAULT_PLAYBACK_VOLUME else value.coerceIn(VOLUME_RANGE)

        // Spec order (protocol.md): the server trims `name`, then truncates to 32. Truncating
        // first would spend the 32-char budget on leading padding the server then throws away,
        // silently shortening what the user sees peers call them. Encode the trimmed name.
        //
        // `spaceToPlus = true` matches java.net.URLEncoder.encode(name, "UTF-8")'s
        // application/x-www-form-urlencoded behaviour byte-for-byte (space -> '+', everything
        // else percent-encoded with uppercase hex) for every case the tests cover — see the
        // Phase 2 migration report for the one untested edge case ('*'/'~') where they diverge.
        private fun encodeName(name: String): String =
            name.trim().take(MAX_NAME_LENGTH).encodeURLParameter(spaceToPlus = true)
    }
}

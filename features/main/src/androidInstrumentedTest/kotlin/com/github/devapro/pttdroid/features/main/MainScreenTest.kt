package com.github.devapro.pttdroid.features.main

import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.devapro.pttdroid.data.settings.AudioOutput
import com.github.devapro.pttdroid.domain.ConnectionStatus
import com.github.devapro.pttdroid.domain.PttState
import com.github.devapro.pttdroid.features.api.main.MainAction
import com.github.devapro.pttdroid.features.api.main.MainState
import com.github.devapro.pttdroid.shared.resources.*
import com.github.devapro.pttdroid.ui.theme.PTTdroidTheme
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What the screen says, and what it dispatches.
 *
 * These are the cases a user hits when nothing is going right — no permission, no server, someone
 * else on the channel — which is exactly where the old build showed nothing at all.
 */
@RunWith(AndroidJUnit4::class)
class MainScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private val actions = mutableListOf<MainAction>()

    /** Nav callbacks are recorded by name, not action: navigation is host state, not an action. */
    private var settingsOpens = 0
    private var historyOpens = 0

    private val connected = PttState(status = ConnectionStatus.Connected, channel = 5, peers = 2)

    private fun show(
        state: MainState,
        historyUnread: Boolean = false,
        audioOutput: AudioOutput = AudioOutput.SPEAKER,
        playbackVolume: Float = 1f,
        canRouteAudioOutput: Boolean = true,
        childMode: Boolean = false,
    ) {
        rule.setContent {
            PTTdroidTheme(darkTheme = true) {
                MainScreen(
                    state = state,
                    endpoint = "10.0.2.2:8000",
                    snackbarHostState = SnackbarHostState(),
                    onAction = { actions += it },
                    historyUnread = historyUnread,
                    onOpenSettings = { settingsOpens++ },
                    onOpenHistory = { historyOpens++ },
                    audioOutput = audioOutput,
                    playbackVolume = playbackVolume,
                    // Pinned rather than left to the platform default: this test class runs on
                    // Android, where it is true, but the assertions below are about the control
                    // and not about which platform is hosting it.
                    canRouteAudioOutput = canRouteAudioOutput,
                    childMode = childMode,
                    onToggleChildMode = {},
                )
            }
        }
    }

    private fun string(resource: StringResource) = runBlocking { getString(resource) }

    @Test
    fun child_mode_hides_all_adult_controls() {
        show(MainState(ptt = connected, micPermissionGranted = true), childMode = true)
        rule.onNodeWithContentDescription(string(Res.string.family_unlock)).assertIsDisplayed()
        rule.onNodeWithContentDescription(string(Res.string.cd_settings)).assertDoesNotExist()
        rule.onNodeWithContentDescription(string(Res.string.cd_history)).assertDoesNotExist()
        rule.onNodeWithContentDescription(string(Res.string.cd_channel_up)).assertDoesNotExist()
        rule.onNodeWithContentDescription(string(Res.string.cd_channel_down)).assertDoesNotExist()
        rule.onNodeWithContentDescription(string(Res.string.cd_audio_volume)).assertDoesNotExist()
        rule.onNodeWithText(string(Res.string.main_disconnect)).assertDoesNotExist()
        rule.onNodeWithText(string(Res.string.ptt_hold_to_talk)).assertIsDisplayed()
    }

    @Test
    fun a_clear_channel_reports_ready_and_counts_the_radios() {
        show(MainState(ptt = connected, micPermissionGranted = true))

        rule.onNodeWithText(string(Res.string.status_ready)).assertIsDisplayed()
        rule.onNodeWithText(
            runBlocking { getPluralString(Res.plurals.peers_online, 2, 2) },
        ).assertIsDisplayed()
        rule.onNodeWithText(string(Res.string.ptt_hold_to_talk)).assertIsDisplayed()
    }

    @Test
    fun offline_shows_the_address_it_cannot_reach_rather_than_hiding_the_ui() {
        // The whole first-run debugging story for a self-hosted relay is "which address?".
        show(MainState(ptt = PttState(), micPermissionGranted = true))

        rule.onNodeWithText(string(Res.string.status_disconnected)).assertIsDisplayed()
        rule.onNodeWithText("10.0.2.2:8000").assertIsDisplayed()
        rule.onNodeWithText(string(Res.string.ptt_offline)).assertIsDisplayed()
        rule.onNodeWithText(string(Res.string.main_connect)).assertIsDisplayed()
    }

    @Test
    fun someone_else_talking_is_named_and_the_reason_is_spelled_out() {
        show(
            MainState(
                ptt = connected.copy(isFloorHeldByOther = true, floorHolderName = "Bob"),
                micPermissionGranted = true,
            ),
        )

        rule.onNodeWithText(string(Res.string.status_receiving_from).format("Bob")).assertIsDisplayed()
        rule.onNodeWithText(string(Res.string.ptt_blocked)).assertIsDisplayed()
        rule.onNodeWithText(string(Res.string.ptt_cap_busy)).assertIsDisplayed()
    }

    @Test
    fun a_missing_microphone_permission_offers_the_fix() {
        show(MainState(ptt = connected, micPermissionGranted = false))

        rule.onNodeWithText(string(Res.string.permission_mic_required)).assertIsDisplayed()
        rule.onNodeWithText(string(Res.string.permission_grant)).performClick()

        rule.runOnIdle { assertTrue(actions.contains(MainAction.InitConnection)) }
    }

    @Test
    fun stepping_the_channel_dispatches_the_new_number() {
        show(MainState(ptt = connected, micPermissionGranted = true))

        rule.onNodeWithContentDescription(string(Res.string.cd_channel_up)).performClick()
        rule.onNodeWithContentDescription(string(Res.string.cd_channel_down)).performClick()

        rule.runOnIdle {
            assertEquals(
                listOf(MainAction.SetChannel(6), MainAction.SetChannel(4)),
                actions.filterIsInstance<MainAction.SetChannel>(),
            )
        }
    }

    @Test
    fun the_channel_ends_disable_instead_of_silently_doing_nothing() {
        show(MainState(ptt = connected.copy(channel = 1), micPermissionGranted = true))

        rule.onNodeWithContentDescription(string(Res.string.cd_channel_down)).assertIsNotEnabled()
        rule.onNodeWithContentDescription(string(Res.string.cd_channel_up)).assertIsEnabled()
    }

    @Test
    fun the_channel_is_locked_while_transmitting() {
        // Switching channels mid-transmission would strand the floor on the old one.
        show(
            MainState(
                ptt = connected.copy(isTransmitting = true),
                micPermissionGranted = true,
            ),
        )

        rule.onNodeWithContentDescription(string(Res.string.cd_channel_up)).assertIsNotEnabled()
        rule.onNodeWithContentDescription(string(Res.string.cd_channel_down)).assertIsNotEnabled()
    }

    @Test
    fun an_error_can_be_dismissed() {
        show(
            MainState(
                ptt = PttState(lastError = "connection refused"),
                micPermissionGranted = true,
            ),
        )

        rule.onNodeWithText("connection refused").assertIsDisplayed()
        rule.onNodeWithContentDescription(string(Res.string.cd_dismiss_error)).performClick()

        rule.runOnIdle { assertTrue(actions.contains(MainAction.DismissError)) }
    }

    @Test
    fun the_session_can_be_started_and_stopped_from_the_status_card() {
        show(MainState(ptt = connected, micPermissionGranted = true))

        rule.onNodeWithText(string(Res.string.main_disconnect)).performClick()

        rule.runOnIdle { assertTrue(actions.contains(MainAction.Disconnect)) }
    }

    @Test
    fun the_gear_opens_settings() {
        show(MainState(ptt = connected, micPermissionGranted = true))

        rule.onNodeWithContentDescription(string(Res.string.cd_settings)).performClick()

        // Navigation is host state, not an action: the gear calls the host callback.
        rule.runOnIdle { assertEquals(1, settingsOpens) }
    }

    @Test
    fun the_speaker_route_is_named_and_not_only_coloured() {
        // docs/ui-design.md: colour belongs to the channel state, so this control has to say
        // which route is live in words.
        show(MainState(ptt = connected, micPermissionGranted = true))

        rule.onNodeWithText(string(Res.string.audio_out_speaker).uppercase()).assertIsDisplayed()
    }

    @Test
    fun the_earpiece_route_is_named_too() {
        show(
            MainState(ptt = connected, micPermissionGranted = true),
            audioOutput = AudioOutput.EARPIECE,
        )

        rule.onNodeWithText(string(Res.string.audio_out_earpiece).uppercase()).assertIsDisplayed()
    }

    @Test
    fun the_earpiece_key_dispatches_the_route_and_the_live_one_reads_as_selected() {
        show(MainState(ptt = connected, micPermissionGranted = true))

        rule.onNodeWithContentDescription(string(Res.string.cd_audio_out_speaker))
            .assertIsSelected()
        rule.onNodeWithContentDescription(string(Res.string.cd_audio_out_earpiece)).performClick()

        rule.runOnIdle {
            assertTrue(actions.contains(MainAction.SetAudioOutput(AudioOutput.EARPIECE)))
        }
    }

    @Test
    fun a_platform_with_one_output_gets_the_slider_and_no_route_keys() {
        // Desktop: domain/canRouteAudioOutput is false there, and an inert pair of keys is
        // worse than no keys.
        show(
            MainState(ptt = connected, micPermissionGranted = true),
            canRouteAudioOutput = false,
        )

        rule.onNodeWithText(string(Res.string.audio_volume).uppercase()).assertIsDisplayed()
        rule.onNodeWithContentDescription(string(Res.string.cd_audio_volume)).assertIsDisplayed()
        rule.onNodeWithContentDescription(string(Res.string.cd_audio_out_earpiece))
            .assertDoesNotExist()
    }

    @Test
    fun a_pending_floor_request_is_visible_rather_than_looking_idle() {
        show(
            MainState(
                ptt = connected.copy(isRequestingFloor = true),
                micPermissionGranted = true,
            ),
        )

        rule.onNodeWithText(string(Res.string.ptt_cap_wait)).assertIsDisplayed()
        rule.onNodeWithText(string(Res.string.ptt_requesting)).assertIsDisplayed()
    }
}

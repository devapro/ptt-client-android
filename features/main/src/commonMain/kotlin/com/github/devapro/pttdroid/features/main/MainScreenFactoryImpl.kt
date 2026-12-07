package com.github.devapro.pttdroid.features.main

import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import com.github.devapro.pttdroid.network.ChannelDirectoryClient
import com.github.devapro.pttdroid.features.api.main.MainAction
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import com.github.devapro.pttdroid.data.settings.AppSettings
import com.github.devapro.pttdroid.data.settings.SettingsRepository
import com.github.devapro.pttdroid.features.api.history.HistoryScreen
import com.github.devapro.pttdroid.features.api.main.MainScreenFactory
import com.github.devapro.pttdroid.features.api.settings.SettingsScreen
import com.github.devapro.pttdroid.history.HistoryBadge
import com.github.devapro.pttdroid.ui.LocalPttUiEffects
import com.github.devapro.pttdroid.ui.rememberPttUiEvents
import org.koin.compose.koinInject

/**
 * The Main screen's root: everything the pre-Voyager host used to thread in is resolved here.
 *
 * [MainViewModel] comes from Koin (registered `single` by [registerMainScreenDi], which is what
 * makes one instance per process the rule rather than a coincidence of who happened to resolve it
 * first), the endpoint / `audioOutput` / `playbackVolume` readouts and the `historyUnread` badge
 * come from `:shared`'s `SettingsRepository` and `HistoryBadge` singles, and the two nav callbacks
 * push this slice's own destinations — the `:features-api:*` `Screen` markers, which is the only
 * thing `:features:main` is allowed to know about Settings and History (no `:features:x` →
 * `:features:y` edge exists, and none is needed to push a screen).
 *
 * The host's [com.github.devapro.pttdroid.ui.PttUiEffects] is where this screen's one-shot events
 * go: [rememberPttUiEvents] collects **this view model's** event channel, so
 * `RequestMicPermission` (from `InitConnectionReducer`/`StartSpeakReducer` when the microphone is
 * not granted yet) reaches the platform prompt. [MainScreen] itself stays a pure function of its
 * arguments — previews and `MainScreenTest` drive it directly, with no Koin or Navigator around.
 */
class MainScreenFactoryImpl : MainScreenFactory {
    @Composable
    override fun CreateMainScreen() {
        val viewModel = koinInject<MainViewModel>()
        val settingsRepository = koinInject<SettingsRepository>()
        val historyBadge = koinInject<HistoryBadge>()
        val effects = LocalPttUiEffects.current
        val navigator = LocalNavigator.currentOrThrow

        val state by viewModel.state.collectAsState()
        val settings by settingsRepository.settings.collectAsState(initial = AppSettings())
        val historyUnread by historyBadge.unread.collectAsState()

        rememberPttUiEvents(viewModel.event, effects)

        val directory = koinInject<ChannelDirectoryClient>()
        val catalog by directory.catalog.collectAsState()
        val scope = rememberCoroutineScope()
        var admin by remember(settings.serverHost, settings.serverPort) { mutableStateOf(false) }
        var picker by remember(settings.serverHost, settings.serverPort) { mutableStateOf(false) }
        var pin by remember(settings.serverHost, settings.serverPort, state.ptt.channel) { mutableStateOf("") }
        LaunchedEffect(settings) {
            while (true) {
                try { directory.refresh(settings) } catch (e: CancellationException) { throw e } catch (_: Exception) {}
                delay(30_000)
            }
        }
        var dismissed by remember(state.ptt.lastError, state.ptt.channel) { mutableStateOf(false) }
        if (!dismissed && state.ptt.lastError?.startsWith("channel_pin_") == true && directory.supported(settings)) AlertDialog(onDismissRequest = { dismissed = true }, title = { Text("Channel PIN") }, text = { OutlinedTextField(pin, { pin = it.filter { c -> c in '0'..'9' }.take(4) }, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword)) }, confirmButton = { TextButton(enabled = pin.length == 4, onClick = { val entered = pin; pin = ""; dismissed = true; scope.launch { directory.enter(settings, state.ptt.channel, entered, false) } }) { Text("Join") } })
        if (admin) ChannelAdminDialog(directory, settings) { admin = false }
        if (picker) AlertDialog(onDismissRequest = { picker = false }, title = { Text("Channels") },
            text = { androidx.compose.foundation.lazy.LazyColumn {
                catalog?.channels?.filter { it.enabled }?.forEach { channel ->
                    item { TextButton(onClick = { viewModel.onAction(MainAction.SetChannel(channel.id)); picker = false }) { Text(channel.label()) } }
                }
            } }, confirmButton = { TextButton(onClick = { picker = false }) { Text("Close") } })
        MainScreen(
            channelControls = if (directory.supported(settings)) {{
                TextButton(onClick = { picker = true }, enabled = catalog != null && !state.ptt.isTransmitting) { Text(catalog?.channels?.firstOrNull { it.id == state.ptt.channel }?.label() ?: "CH") }
                TextButton(onClick = { admin = true }) { Text("Admin") }
            }} else null,
            state = state,
            endpoint = "${settings.serverHost}:${settings.serverPort}",
            snackbarHostState = effects.snackbarHostState,
            onAction = viewModel::onAction,
            historyUnread = historyUnread,
            onOpenSettings = { navigator.push(SettingsScreen) },
            onOpenHistory = { navigator.push(HistoryScreen) },
            audioOutput = settings.audioOutput,
            playbackVolume = settings.playbackVolume,
        )
    }
}

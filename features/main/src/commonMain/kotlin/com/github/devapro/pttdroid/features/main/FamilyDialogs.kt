package com.github.devapro.pttdroid.features.main

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.github.devapro.pttdroid.data.settings.AppSettings
import com.github.devapro.pttdroid.shared.resources.*
import org.jetbrains.compose.resources.stringResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

private fun cleanPin(value: String) = value.filter { it in '0'..'9' }.take(4)

@Composable
private fun PinField(value: String, onChange: (String) -> Unit, label: String, enabled: Boolean = true) {
    OutlinedTextField(
        value = value, onValueChange = { onChange(cleanPin(it)) },
        label = { Text(label) }, singleLine = true, enabled = enabled,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
internal fun FamilySetup(initialName: String, onDismiss: () -> Unit, onComplete: suspend (String, String, Boolean) -> Unit) {
    var name by remember { mutableStateOf(initialName) }
    var pin by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var child by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) {
            Column(
                modifier = Modifier.widthIn(max = 440.dp).fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(Res.string.app_name), style = MaterialTheme.typography.headlineMedium)
                Text(stringResource(Res.string.family_setup_title), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(Res.string.family_setup_hint))
                OutlinedTextField(name, { name = it.take(AppSettings.MAX_NAME_LENGTH) },
                    label = { Text(stringResource(Res.string.settings_display_name)) },
                    singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
                PinField(pin, { pin = it }, stringResource(Res.string.family_pin), !busy)
                PinField(confirm, { confirm = it }, stringResource(Res.string.family_pin_confirm), !busy)
                if (confirm.length == 4 && confirm != pin) Text(stringResource(Res.string.family_pin_mismatch),
                    color = MaterialTheme.colorScheme.error)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = child, onCheckedChange = { child = it }, enabled = !busy)
                    Text(stringResource(Res.string.family_start_child))
                }
                if (failed) Text(stringResource(Res.string.family_save_error), color = MaterialTheme.colorScheme.error)
                Button(enabled = !busy && name.isNotBlank() && pin.length == 4 && pin == confirm,
                    modifier = Modifier.fillMaxWidth(), onClick = {
                        busy = true
                        failed = false
                        scope.launch {
                            try { onComplete(name, pin, child) }
                            catch (e: CancellationException) { throw e }
                            catch (_: Exception) { failed = true }
                            finally { busy = false }
                        }
                    }) { Text(stringResource(Res.string.family_setup_done)) }
                TextButton(enabled = !busy, onClick = onDismiss) { Text(stringResource(Res.string.family_cancel)) }
            }
        }
    }
}

@Composable
internal fun FamilyUnlock(onDismiss: () -> Unit, onVerify: suspend (String) -> Boolean) {
    var pin by remember { mutableStateOf("") }
    var failed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(Res.string.family_unlock)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PinField(pin, { pin = it; failed = false }, stringResource(Res.string.family_pin), !busy)
                for (row in listOf(listOf("1","2","3"), listOf("4","5","6"), listOf("7","8","9"), listOf("C","0","⌫"))) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (digit in row) OutlinedButton(modifier = Modifier.weight(1f), enabled = !busy,
                            onClick = {
                                failed = false
                                pin = when(digit) { "C" -> ""; "⌫" -> pin.dropLast(1); else -> cleanPin(pin + digit) }
                            }) { Text(digit) }
                    }
                }
                if (failed) Text(stringResource(Res.string.family_pin_wrong), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && pin.length == 4, onClick = {
                busy = true
                scope.launch {
                    try {
                        if (!onVerify(pin)) { failed = true; pin = ""; delay(800) }
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { failed = true; pin = "" }
                    finally { busy = false }
                }
            }) { Text(stringResource(Res.string.family_unlock_action)) }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text(stringResource(Res.string.family_cancel)) } },
    )
}

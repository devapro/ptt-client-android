package com.github.devapro.pttdroid.features.main

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.github.devapro.pttdroid.data.settings.AppSettings
import com.github.devapro.pttdroid.network.*
import com.github.devapro.pttdroid.shared.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

private data class EditRow(val id:Int, val name:String, val enabled:Boolean, val existingPin:Boolean, val pin:String?=null)

@Composable internal fun ChannelAdminDialog(directory: ChannelDirectoryClient, settings: AppSettings, onDismiss: () -> Unit) {
    var catalog by remember { mutableStateOf<ChannelCatalog?>(null) }
    var rows by remember { mutableStateOf(emptyList<EditRow>()) }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    fun load() {
        if (busy || password.length != 6) return
        val credential = password
        busy=true
        scope.launch {
        try {
            val c = directory.login(settings, credential)
            catalog=c
            rows=c.channels.sortedBy { it.id }.map { EditRow(it.id,it.name,it.enabled,it.requiresPin) }
            status=""
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { status=e.message ?: "Server unavailable" }
        finally { busy=false }
        }
    }
    fun change(id:Int, action:(EditRow)->EditRow) { rows=rows.map { if(it.id==id) action(it) else it } }
    Dialog(onDismissRequest={ if(!busy) onDismiss() }, properties=DialogProperties(usePlatformDefaultWidth=false)) {
        Surface(modifier=Modifier.widthIn(max=850.dp).fillMaxWidth(.95f).fillMaxHeight(.9f), shape=MaterialTheme.shapes.large) {
            Column(Modifier.padding(16.dp), verticalArrangement=Arrangement.spacedBy(6.dp)) {
                Text(stringResource(Res.string.channel_admin), style=MaterialTheme.typography.titleLarge)
                Text(stringResource(Res.string.channel_admin_hint), style=MaterialTheme.typography.bodySmall)
                OutlinedTextField(password,{password=it.filter { c -> c in '0'..'9' }.take(6) }, label={Text(stringResource(Res.string.channel_admin_password))},
                    singleLine=true, enabled=!busy, visualTransformation=PasswordVisualTransformation(),
                    keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.NumberPassword, imeAction=ImeAction.Done),
                    keyboardActions=KeyboardActions(onDone={if (catalog == null) load()}),
                    modifier=Modifier.fillMaxWidth().focusRequester(focus).onPreviewKeyEvent { event ->
                        if (catalog == null && (event.key == Key.Enter || event.key == Key.NumPadEnter)) {
                            if (event.type == KeyEventType.KeyDown) load()
                            true
                        } else false
                    })
                LaunchedEffect(catalog == null, busy) { if (catalog == null && !busy) focus.requestFocus() }
                if (status.isNotEmpty()) Text(status, style=MaterialTheme.typography.bodySmall)
                if (catalog == null) {
                    Button(enabled=!busy && password.length == 6, onClick=::load) { Text(stringResource(Res.string.channel_admin_login)) }
                    TextButton(enabled=!busy,onClick=onDismiss){Text(stringResource(Res.string.channel_cancel))}
                } else {
                val numberWidth = 28.dp
                val pinWidth = 140.dp
                val activeWidth = 50.dp
                val columnGap = 6.dp
                val actionPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(columnGap),
                ) {
                    Text("N.", Modifier.width(numberWidth), style = MaterialTheme.typography.labelMedium)
                    Text(stringResource(Res.string.channel_name), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                    Text("PIN", Modifier.width(pinWidth), style = MaterialTheme.typography.labelMedium)
                    Box(Modifier.width(activeWidth), contentAlignment = Alignment.Center) {
                        Text(stringResource(Res.string.channel_enabled), style = MaterialTheme.typography.labelMedium)
                    }
                }
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(rows, key = { it.id }) { row ->
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            // All four cells share the same row; secondary PIN actions cannot
                            // shift the name, PIN or checkbox vertically out of alignment.
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(columnGap),
                            ) {
                                Text(row.id.toString().padStart(2, '0'), Modifier.width(numberWidth))
                                OutlinedTextField(
                                    row.name,
                                    { v -> change(row.id) { it.copy(name = v.take(64)) } },
                                    modifier = Modifier.weight(1f),
                                    singleLine = true,
                                    enabled = !busy,
                                    textStyle = MaterialTheme.typography.bodyMedium,
                                )
                                OutlinedTextField(
                                    row.pin.orEmpty(),
                                    { v -> change(row.id) { it.copy(pin = v.filter { c -> c in '0'..'9' }.take(4).ifEmpty { null }) } },
                                    modifier = Modifier.width(pinWidth),
                                    placeholder = {
                                        Text(stringResource(when {
                                            row.pin == "" -> Res.string.channel_pin_removal_pending
                                            row.existingPin && row.pin == null -> Res.string.channel_pin_set
                                            else -> Res.string.channel_pin_new
                                        }), style = MaterialTheme.typography.bodySmall, maxLines = 1)
                                    },
                                    textStyle = MaterialTheme.typography.bodyMedium,
                                    visualTransformation = PasswordVisualTransformation(),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                                    singleLine = true,
                                    enabled = !busy,
                                )
                                Box(Modifier.width(activeWidth), contentAlignment = Alignment.Center) {
                                    Checkbox(row.enabled, { v -> change(row.id) { it.copy(enabled = v) } }, enabled = !busy)
                                }
                            }
                            if (row.existingPin || row.pin != null) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(columnGap),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Spacer(Modifier.width(numberWidth))
                                    Spacer(Modifier.weight(1f))
                                    Row(Modifier.width(pinWidth), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                        if (row.existingPin && row.pin != "") {
                                            TextButton(
                                                enabled = !busy,
                                                onClick = { change(row.id) { it.copy(pin = "") } },
                                                modifier = Modifier.height(32.dp),
                                                contentPadding = actionPadding,
                                            ) { Text(stringResource(Res.string.channel_pin_remove), style = MaterialTheme.typography.labelSmall) }
                                        }
                                        if (row.pin != null) {
                                            TextButton(
                                                enabled = !busy,
                                                onClick = { change(row.id) { it.copy(pin = null) } },
                                                modifier = Modifier.height(32.dp),
                                                contentPadding = actionPadding,
                                            ) { Text(stringResource(Res.string.channel_cancel), style = MaterialTheme.typography.labelSmall) }
                                        }
                                    }
                                    Spacer(Modifier.width(activeWidth))
                                }
                            }
                            HorizontalDivider()
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End) {
                    TextButton(enabled=!busy,onClick=::load){Text(stringResource(Res.string.channel_reload))}
                    TextButton(enabled=!busy,onClick=onDismiss){Text(stringResource(Res.string.channel_cancel))}
                    Button(enabled=!busy && catalog!=null && password.length == 6 && rows.all{it.pin==null || it.pin.isEmpty() || it.pin.length==4},
                        onClick={
                            if (busy) return@Button
                            val old=catalog ?: return@Button
                            val edits=rows.filter{r->val prior=old.channels.firstOrNull{it.id==r.id};r.pin!=null || prior?.name!=r.name || prior?.enabled!=r.enabled}
                                .map{ChannelEdit(it.id,it.name,it.enabled,it.pin)}
                            val credential = password
                            busy = true
                            status = ""
                            scope.launch{
                                try {
                                    directory.save(settings,credential,ChannelUpdate(old.revision,edits))
                                    // The directory publishes the returned catalog itself.
                                    // Close only after the server confirms the save.
                                    onDismiss()
                                } catch(e:CancellationException){throw e}
                                catch(e:Exception){status=e.message?:"Save failed"}
                                finally{busy=false}
                            }
                        }){Text(stringResource(Res.string.channel_save))}
                }
                }
            }
        }
    }
}

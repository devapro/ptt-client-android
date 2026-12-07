package com.github.devapro.pttdroid.features.main

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.devapro.pttdroid.data.settings.AppSettings
import com.github.devapro.pttdroid.domain.MultiRxState
import com.github.devapro.pttdroid.shared.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun MultiRxPanel(active: Int, selected: Set<Int>, rx: MultiRxState, onSave: (Set<Int>) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        TextButton(onClick = { open = true }) {
            Text(stringResource(Res.string.rx_channels, (selected + active).sorted().joinToString(", ")), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (selected.isNotEmpty()) {
            val speaker = rx.current
            Text(if (speaker == null) "" else stringResource(Res.string.rx_playing, "CH ${speaker.channel} · ${speaker.sender.orEmpty()}"), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(stringResource(Res.string.rx_waiting, rx.waiting), style = MaterialTheme.typography.labelSmall)
        }
    }
    if (open) {
        var pending by remember { mutableStateOf(selected) }
        AlertDialog(onDismissRequest = { open = false }, title = { Text(stringResource(Res.string.rx_configure)) },
            text = { LazyColumn(Modifier.heightIn(max = 320.dp)) {
                items(AppSettings.CHANNEL_RANGE.toList()) { id ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = id == active || id in pending, enabled = id != active,
                            onCheckedChange = { pending = if (it) pending + id else pending - id })
                        Text("CH ${id.toString().padStart(2, '0')}" + if (id == active) " · TX + RX" else if (id in rx.connected) " · ✓" else "")
                    }
                }
            } },
            confirmButton = { TextButton(onClick = { onSave(pending - active); open = false }) { Text(stringResource(Res.string.rx_save)) } },
            dismissButton = { TextButton(onClick = { open = false }) { Text(stringResource(Res.string.rx_cancel)) } })
    }
}

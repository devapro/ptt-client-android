package com.github.devapro.pttdroid.features.main

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.dp
import com.github.devapro.pttdroid.audio.VoxActivity
import com.github.devapro.pttdroid.shared.resources.*
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VoxGate(sensitivity: Int, level: Float, listening: Boolean, blocked: Boolean,
                     onChange: (Int) -> Unit, onFinished: () -> Unit, peak: Float = -60f) {
    val db = VoxActivity.thresholdDb(sensitivity).toFloat()
    val shownLevel = if (listening) level else -60f
    val trackColor = MaterialTheme.colorScheme.surfaceVariant
    val meterColor = when { !listening || blocked -> Color.Gray; shownLevel >= db -> Color(0xff32c984); else -> Color(0xff4b9ce2) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(Res.string.vox_gate_label, db.roundToInt()), style = MaterialTheme.typography.labelMedium)
            Text(stringResource(Res.string.vox_meter_label, shownLevel.roundToInt()), style = MaterialTheme.typography.labelMedium)
        }
        Slider(
            value = db,
            onValueChange = { onChange(VoxActivity.sensitivityForDb(it)) },
            onValueChangeFinished = onFinished,
            valueRange = -56f..-20f,
            modifier = Modifier.fillMaxWidth(),
            thumb = {
                Canvas(Modifier.size(20.dp, 24.dp)) {
                    drawPath(Path().apply { moveTo(0f, 0f); lineTo(size.width, 0f); lineTo(size.width/2, size.height*.68f); close() }, Color(0xff4b9ce2))
                }
            },
            track = {
                Canvas(Modifier.fillMaxWidth().height(18.dp)) {
                    val fraction = ((shownLevel + 56f) / 36f).coerceIn(0f,1f)
                    val barHeight = 8.dp.toPx()
                    val top = (size.height - barHeight) / 2f
                    drawRoundRect(trackColor, topLeft = Offset(0f, top), size = Size(size.width, barHeight), cornerRadius = CornerRadius(4.dp.toPx()))
                    drawRoundRect(meterColor, topLeft = Offset(0f, top), size = Size(size.width * fraction, barHeight), cornerRadius = CornerRadius(4.dp.toPx()))
                    if (listening && peak >= -56f) {
                        val x = size.width * ((peak + 56f) / 36f).coerceIn(0f,1f)
                        drawLine(Color(0xffe69b19), Offset(x, 0f), Offset(x, size.height), strokeWidth = 2.dp.toPx())
                    }
                }
            },
        )
    }
}

package com.github.devapro.pttdroid.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import org.jetbrains.compose.resources.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.github.devapro.pttdroid.data.settings.AppSettings
import com.github.devapro.pttdroid.shared.resources.*
import org.jetbrains.compose.resources.DrawableResource
import com.github.devapro.pttdroid.ui.theme.PTTdroidTheme
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * Channel −/+ as a single pill.
 *
 * It used to be a full-width `SpaceEvenly` row, which threw − and + against opposite edges of
 * the phone: two targets a thumb cannot reach without regripping, on a screen whose whole
 * premise is one-handed use. Grouped tightly instead, and the number is width-locked so
 * stepping 9 → 10 does not shove the buttons sideways.
 *
 * Bounds are enforced here as well as in the reducer so the ends visibly disable rather than
 * silently doing nothing.
 */
@Composable
fun ChannelSelector(
    channel: Int,
    enabled: Boolean,
    onChannelChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val range = AppSettings.CHANNEL_RANGE
    val style = MaterialTheme.typography.displayMedium
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val textWidth = remember(range, style, measurer, density) {
        val widest = range.maxOf { id ->
            measurer.measure(AnnotatedString(id.toString().padStart(2, '0')), style = style,
                softWrap = false, maxLines = 1).size.width
        }
        maxOf(64.dp, with(density) { widest.toDp() } + 2.dp)
    }

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(Res.string.channel_label).uppercase(),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Surface(
            modifier = Modifier.padding(top = 6.dp).width(textWidth + 128.dp).alpha(if (enabled) 1f else 0.45f),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                StepButton(
                    icon = Res.drawable.ic_minus,
                    description = Res.string.cd_channel_down,
                    enabled = enabled && channel > range.first,
                    onClick = { onChannelChange(channel - 1) },
                )
                Text(
                    text = channel.toString().padStart(2, '0'),
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.displayMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                StepButton(
                    icon = Res.drawable.ic_plus,
                    description = Res.string.cd_channel_up,
                    enabled = enabled && channel < range.last,
                    onClick = { onChannelChange(channel + 1) },
                )
            }
        }
    }
}

@Composable
private fun StepButton(
    icon: DrawableResource,
    description: StringResource,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    FilledTonalIconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(52.dp),
        colors = IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = stringResource(description),
            modifier = Modifier.size(26.dp),
        )
    }
}

@Preview
@Composable
private fun ChannelSelectorPreview() {
    PTTdroidTheme {
        ChannelSelector(channel = 3, enabled = true, onChannelChange = {})
    }
}

@Preview
@Composable
private fun ChannelSelectorLockedPreview() {
    PTTdroidTheme {
        ChannelSelector(channel = 99, enabled = false, onChannelChange = {})
    }
}

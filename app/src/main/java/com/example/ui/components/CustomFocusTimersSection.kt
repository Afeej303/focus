package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.theme.VesperOnPrimary
import com.example.ui.theme.VesperOnSurface
import com.example.ui.theme.VesperOnSurfaceVariant
import com.example.ui.theme.VesperPrimary
import com.example.ui.theme.VesperSurfaceContainer
import com.example.ui.theme.VesperSurfaceContainerLow
import kotlin.math.roundToInt

private data class TimerPreset(val minutes: Int, val labelRes: Int)

@Composable
fun CustomFocusTimersSection(
    selectedMinutes: Int,
    onDurationChange: (Int) -> Unit,
    onStartTimer: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val presets = remember {
        listOf(
            TimerPreset(15, R.string.preset_quick),
            TimerPreset(25, R.string.preset_classic),
            TimerPreset(45, R.string.preset_sprint),
            TimerPreset(90, R.string.preset_deep),
        )
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.custom_timers_title),
                style = MaterialTheme.typography.titleMedium,
                color = VesperOnSurface,
            )
            Text(
                text = "$selectedMinutes min",
                style = MaterialTheme.typography.titleMedium.copy(
                    fontFamily = MaterialTheme.typography.displayMedium.fontFamily,
                    fontFeatureSettings = "tnum",
                ),
                color = VesperPrimary,
                modifier = Modifier.testTag("custom_duration_readout"),
            )
        }

        // Preset Duration Tiles (15m Quick, 25m Classic, 45m Sprint, 90m Deep)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            presets.forEach { preset ->
                val isSelected = selectedMinutes == preset.minutes
                val tileColor = if (isSelected) VesperPrimary else VesperOnSurfaceVariant
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .testTag("preset_tile_${preset.minutes}")
                        .minimumInteractiveComponentSize()
                        .then(
                            if (isSelected) {
                                Modifier.neuPressed(
                                    cornerRadius = 16.dp,
                                    backgroundColor = VesperSurfaceContainerLow,
                                )
                            } else {
                                Modifier.neuRaised(
                                    cornerRadius = 16.dp,
                                    backgroundColor = VesperSurfaceContainer,
                                    depth = NeuDepth.RaisedSmall,
                                )
                            }
                        )
                        .clip(RoundedCornerShape(16.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = ripple(color = VesperPrimary),
                            role = Role.Button,
                            onClick = { onDurationChange(preset.minutes) },
                        )
                        .padding(vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "${preset.minutes}m",
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontFamily = MaterialTheme.typography.displayMedium.fontFamily,
                            fontFeatureSettings = "tnum",
                        ),
                        color = tileColor,
                    )
                    Text(
                        text = stringResource(preset.labelRes),
                        style = MaterialTheme.typography.labelSmall,
                        color = tileColor,
                    )
                }
            }
        }

        // Neumorphic Duration Slider + Start CTA
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .neuRaised(
                    cornerRadius = 20.dp,
                    backgroundColor = VesperSurfaceContainer,
                    depth = NeuDepth.Raised,
                )
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            NeumorphicDurationSlider(
                minutes = selectedMinutes,
                onMinutesChanged = onDurationChange,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.custom_timers_range),
                    style = MaterialTheme.typography.labelSmall,
                    color = VesperOnSurfaceVariant,
                )

                Box(
                    modifier = Modifier
                        .testTag("start_timer_button")
                        .minimumInteractiveComponentSize()
                        .neuRaised(
                            cornerRadius = 999.dp,
                            backgroundColor = VesperPrimary,
                            depth = NeuDepth.RaisedSmall,
                        )
                        .clip(CircleShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = ripple(color = VesperOnPrimary),
                            role = Role.Button,
                            onClick = { onStartTimer(selectedMinutes) },
                        )
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.start_timer),
                        style = MaterialTheme.typography.labelMedium,
                        color = VesperOnPrimary,
                    )
                }
            }
        }
    }
}

@Composable
private fun NeumorphicDurationSlider(
    minutes: Int,
    onMinutesChanged: (Int) -> Unit,
) {
    val minVal = 5f
    val maxVal = 120f
    val fraction = ((minutes - minVal) / (maxVal - minVal)).coerceIn(0f, 1f)
    val thumbSizeDp = 22.dp
    val density = LocalDensity.current

    fun snapMinutesFromX(xPx: Float, widthPx: Float): Int {
        if (widthPx <= 0f) return minutes
        val rawFrac = (xPx / widthPx).coerceIn(0f, 1f)
        val rawMinutes = minVal + rawFrac * (maxVal - minVal)
        return ((rawMinutes / 5f).roundToInt() * 5).coerceIn(5, 120)
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(32.dp)
            .testTag("custom_timer_slider"),
        contentAlignment = Alignment.CenterStart,
    ) {
        val totalWidthPx = with(density) { maxWidth.toPx() }
        val thumbSizePx = with(density) { thumbSizeDp.toPx() }
        val usableWidthPx = (totalWidthPx - thumbSizePx).coerceAtLeast(1f)
        val thumbOffsetPx = (fraction * usableWidthPx).roundToInt()

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(32.dp)
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        onMinutesChanged(snapMinutesFromX(offset.x, totalWidthPx))
                    }
                }
                .pointerInput(Unit) {
                    detectDragGestures { change, _ ->
                        change.consume()
                        onMinutesChanged(snapMinutesFromX(change.position.x, totalWidthPx))
                    }
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            // Recessed Track
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(12.dp)
                    .neuPressed(
                        cornerRadius = 6.dp,
                        backgroundColor = VesperSurfaceContainerLow,
                    )
                    .clip(CircleShape),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction.coerceAtLeast(0.03f))
                        .fillMaxHeight()
                        .background(VesperPrimary, CircleShape),
                )
            }

            // Thumb (#F1F4FA with 3dp #FF5C00 border)
            Box(
                modifier = Modifier
                    .offset { IntOffset(x = thumbOffsetPx, y = 0) }
                    .size(thumbSizeDp)
                    .neuRaised(
                        backgroundColor = VesperOnSurface,
                        depth = NeuDepth.RaisedSmall,
                        isCircle = true,
                    )
                    .border(width = 3.dp, color = VesperPrimary, shape = CircleShape),
            )
        }
    }
}

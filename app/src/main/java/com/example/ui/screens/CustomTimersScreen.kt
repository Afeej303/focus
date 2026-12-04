package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.components.CustomFocusTimersSection
import com.example.ui.components.NeuDepth
import com.example.ui.components.neuPressed
import com.example.ui.components.neuRaised
import com.example.ui.state.AmbientTrack
import com.example.ui.state.VesperUiState
import com.example.ui.theme.VesperOnSurface
import com.example.ui.theme.VesperOnSurfaceVariant
import com.example.ui.theme.VesperPrimary
import com.example.ui.theme.VesperSurfaceContainer
import com.example.ui.theme.VesperSurfaceContainerLow

@Composable
fun CustomTimersScreen(
    uiState: VesperUiState,
    onDurationChange: (Int) -> Unit,
    onStartTimer: (Int) -> Unit,
    onOpenOverlay: () -> Unit,
    onSelectAmbientTrack: (AmbientTrack) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tracks = remember {
        listOf(
            AmbientTrack.NIGHT_RAIN to R.string.audio_track_rain,
            AmbientTrack.BROWN_NOISE to R.string.audio_track_brown_noise,
            AmbientTrack.VESPER_HUM to R.string.audio_track_vesper_hum,
        )
    }

    BoxWithConstraints(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        val maxContentWidth = if (maxWidth >= 720.dp) 680.dp else 480.dp

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = maxContentWidth),
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            item(key = "timers_header") {
                Column {
                    Text(
                        text = stringResource(R.string.timers_title),
                        style = MaterialTheme.typography.headlineMedium,
                        color = VesperOnSurface,
                    )
                    Text(
                        text = stringResource(R.string.timers_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = VesperOnSurfaceVariant,
                    )
                }
            }

            item(key = "active_session_card") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .neuRaised(
                            cornerRadius = 20.dp,
                            backgroundColor = VesperSurfaceContainer,
                            depth = NeuDepth.Raised,
                        )
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column {
                            Text(
                                text = stringResource(R.string.timers_active_session),
                                style = MaterialTheme.typography.labelSmall,
                                color = VesperPrimary,
                            )
                            Text(
                                text = uiState.timer.sessionTitle,
                                style = MaterialTheme.typography.titleMedium,
                                color = VesperOnSurface,
                            )
                        }

                        Text(
                            text = uiState.timer.formattedTime,
                            style = MaterialTheme.typography.headlineMedium.copy(
                                fontFamily = MaterialTheme.typography.displayMedium.fontFamily,
                                fontFeatureSettings = "tnum",
                            ),
                            color = VesperOnSurface,
                        )
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .neuPressed(
                                cornerRadius = 4.dp,
                                backgroundColor = VesperSurfaceContainerLow,
                            )
                            .clip(CircleShape),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(uiState.timer.progressFraction.coerceAtLeast(0.02f))
                                .fillMaxHeight()
                                .background(VesperPrimary, CircleShape),
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (uiState.timer.isPaused) {
                                stringResource(R.string.overlay_session_paused)
                            } else {
                                uiState.timer.untilLabel
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = VesperOnSurfaceVariant,
                        )

                        Row(
                            modifier = Modifier
                                .testTag("timers_open_overlay_button")
                                .minimumInteractiveComponentSize()
                                .neuRaised(
                                    cornerRadius = 999.dp,
                                    backgroundColor = VesperSurfaceContainer,
                                    depth = NeuDepth.RaisedSmall,
                                )
                                .clip(CircleShape)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = ripple(color = VesperPrimary),
                                    role = Role.Button,
                                    onClick = onOpenOverlay,
                                )
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.timers_resume_overlay),
                                style = MaterialTheme.typography.labelSmall,
                                color = VesperPrimary,
                            )
                            Icon(
                                imageVector = Icons.Outlined.OpenInNew,
                                contentDescription = null,
                                tint = VesperPrimary,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                }
            }

            item(key = "timers_controls") {
                CustomFocusTimersSection(
                    selectedMinutes = uiState.preferences.customDurationMinutes,
                    onDurationChange = onDurationChange,
                    onStartTimer = onStartTimer,
                )
            }

            item(key = "ambient_soundscapes") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = stringResource(R.string.audio_sheet_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = VesperOnSurface,
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        tracks.forEach { (track, labelRes) ->
                            val isActive = uiState.activeAmbientTrack == track
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                                    .then(
                                        if (isActive) {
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
                                    .clickable { onSelectAmbientTrack(track) }
                                    .padding(horizontal = 8.dp, vertical = 12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = if (isActive) Icons.Outlined.Stop else Icons.Outlined.MusicNote,
                                    contentDescription = null,
                                    tint = if (isActive) VesperPrimary else VesperOnSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = stringResource(labelRes),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isActive) VesperPrimary else VesperOnSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

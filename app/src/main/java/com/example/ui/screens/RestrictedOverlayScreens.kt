package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.HourglassBottom
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Settings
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.AppRuleMode
import com.example.data.PendingAppRuleChange
import com.example.service.AppBlockNotice
import com.example.ui.components.NeuDepth
import com.example.ui.components.neuPressed
import com.example.ui.components.neuRaised
import com.example.ui.theme.VesperError
import com.example.ui.theme.VesperOnPrimary
import com.example.ui.theme.VesperOnSurface
import com.example.ui.theme.VesperOnSurfaceVariant
import com.example.ui.theme.VesperPrimary
import com.example.ui.theme.VesperSurface
import com.example.ui.theme.VesperSurfaceContainer
import com.example.ui.theme.VesperSurfaceContainerLow

/**
 * Full-screen fail-closed gate shown whenever `Settings.Global.AUTO_TIME` is turned off.
 * Only Settings, SystemUI, dialer/emergency packages, and Vesper Focus remain reachable
 * until automatic date & time is re-enabled.
 */
@Composable
fun AutoTimeRestrictedScreen(
    onOpenDateTimeSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(VesperSurface)
            .safeDrawingPadding()
            .testTag("auto_time_restricted_screen"),
        contentAlignment = Alignment.Center,
    ) {
        val maxContentWidth = if (maxWidth >= 720.dp) 520.dp else 440.dp

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = maxContentWidth)
                .padding(horizontal = 28.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(96.dp)
                    .neuRaised(
                        cornerRadius = 48.dp,
                        backgroundColor = VesperSurfaceContainer,
                        depth = NeuDepth.Raised,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(66.dp)
                        .neuPressed(
                            cornerRadius = 33.dp,
                            backgroundColor = VesperSurfaceContainerLow,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Schedule,
                        contentDescription = stringResource(R.string.auto_time_restricted_title),
                        tint = VesperPrimary,
                        modifier = Modifier.size(34.dp),
                    )
                }
            }

            Box(
                modifier = Modifier
                    .neuPressed(
                        cornerRadius = 999.dp,
                        backgroundColor = VesperSurfaceContainerLow,
                    )
                    .padding(horizontal = 14.dp, vertical = 6.dp),
            ) {
                Text(
                    text = stringResource(R.string.auto_time_restricted_badge),
                    style = MaterialTheme.typography.labelSmall,
                    color = VesperError,
                )
            }

            Text(
                text = stringResource(R.string.auto_time_restricted_title),
                style = MaterialTheme.typography.headlineMedium,
                color = VesperOnSurface,
                textAlign = TextAlign.Center,
            )

            Text(
                text = stringResource(R.string.auto_time_restricted_body),
                style = MaterialTheme.typography.bodyMedium,
                color = VesperOnSurfaceVariant,
                textAlign = TextAlign.Center,
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .neuPressed(
                        cornerRadius = 20.dp,
                        backgroundColor = VesperSurfaceContainerLow,
                    )
                    .padding(horizontal = 18.dp, vertical = 14.dp),
            ) {
                Text(
                    text = stringResource(R.string.auto_time_restricted_allowed_note),
                    style = MaterialTheme.typography.labelSmall,
                    color = VesperOnSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Spacer(modifier = Modifier.height(4.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("auto_time_open_settings_button")
                    .minimumInteractiveComponentSize()
                    .neuRaised(
                        cornerRadius = 22.dp,
                        backgroundColor = VesperPrimary,
                        depth = NeuDepth.Raised,
                    )
                    .clip(CircleShape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = ripple(color = VesperOnPrimary),
                        role = Role.Button,
                        onClick = onOpenDateTimeSettings,
                    )
                    .padding(horizontal = 24.dp, vertical = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Filled.Settings,
                    contentDescription = null,
                    tint = VesperOnPrimary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = stringResource(R.string.auto_time_open_settings_cta),
                    style = MaterialTheme.typography.labelLarge,
                    color = VesperOnPrimary,
                )
            }
        }
    }
}

/**
 * Full-screen block screen displayed when a user is kicked back from a [AppRuleMode.BLOCKED]
 * app or a [AppRuleMode.DAILY_LIMIT] app whose daily allowance has been reached.
 *
 * Intentionally has NO extend, snooze, or bypass button.
 */
@Composable
fun AppRuleBlockedScreen(
    notice: AppBlockNotice,
    pendingChange: PendingAppRuleChange?,
    effectiveNowMillis: Long,
    onReturnToVesper: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isDailyLimit = notice.mode == AppRuleMode.DAILY_LIMIT
    val usedMinutes = ((notice.usedMillisToday + 59_999L) / 60_000L).toInt().coerceAtLeast(0)
    val limitMinutes = notice.limitMinutes ?: 0

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(VesperSurface)
            .safeDrawingPadding()
            .testTag("app_rule_blocked_screen"),
        contentAlignment = Alignment.Center,
    ) {
        val maxContentWidth = if (maxWidth >= 720.dp) 520.dp else 440.dp

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = maxContentWidth)
                .padding(horizontal = 28.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(96.dp)
                    .neuRaised(
                        cornerRadius = 48.dp,
                        backgroundColor = VesperSurfaceContainer,
                        depth = NeuDepth.Raised,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(66.dp)
                        .neuPressed(
                            cornerRadius = 33.dp,
                            backgroundColor = VesperSurfaceContainerLow,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (isDailyLimit) Icons.Filled.HourglassBottom else Icons.Filled.Block,
                        contentDescription = notice.appName,
                        tint = VesperError,
                        modifier = Modifier.size(34.dp),
                    )
                }
            }

            Box(
                modifier = Modifier
                    .neuPressed(
                        cornerRadius = 999.dp,
                        backgroundColor = VesperSurfaceContainerLow,
                    )
                    .padding(horizontal = 14.dp, vertical = 6.dp),
            ) {
                Text(
                    text = stringResource(
                        if (isDailyLimit) R.string.app_block_daily_limit_badge
                        else R.string.app_block_blocked_badge,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = VesperError,
                )
            }

            Text(
                text = notice.appName.ifBlank { notice.packageName },
                style = MaterialTheme.typography.headlineMedium,
                color = VesperOnSurface,
                textAlign = TextAlign.Center,
            )

            Text(
                text = if (isDailyLimit) {
                    stringResource(
                        R.string.app_block_daily_limit_body,
                        usedMinutes,
                        limitMinutes,
                    )
                } else {
                    stringResource(R.string.app_block_blocked_body)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = VesperOnSurfaceVariant,
                textAlign = TextAlign.Center,
            )

            if (pendingChange != null) {
                val remainingLabel = formatPendingRemaining(
                    effectiveAtMillis = pendingChange.effectiveAtMillis,
                    nowMillis = effectiveNowMillis,
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .neuPressed(
                            cornerRadius = 18.dp,
                            backgroundColor = VesperSurfaceContainerLow,
                        )
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.app_rules_pending_effective_in, remainingLabel),
                        style = MaterialTheme.typography.labelSmall,
                        color = VesperPrimary,
                        textAlign = TextAlign.Center,
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("app_block_return_button")
                    .minimumInteractiveComponentSize()
                    .neuRaised(
                        cornerRadius = 22.dp,
                        backgroundColor = VesperSurfaceContainer,
                        depth = NeuDepth.Raised,
                    )
                    .clip(CircleShape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = ripple(color = VesperPrimary),
                        role = Role.Button,
                        onClick = onReturnToVesper,
                    )
                    .padding(horizontal = 24.dp, vertical = 15.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.app_block_return_cta),
                    style = MaterialTheme.typography.labelLarge,
                    color = VesperOnSurface,
                )
            }
        }
    }
}

internal fun formatPendingRemaining(
    effectiveAtMillis: Long,
    nowMillis: Long,
): String {
    val diffMs = (effectiveAtMillis - nowMillis).coerceAtLeast(0L)
    val totalMinutes = ((diffMs + 59_999L) / 60_000L).toInt()
    val hours = totalMinutes / 60
    val minutes = totalMinutes % 60
    return when {
        hours > 0 && minutes > 0 -> "${hours}h ${minutes}m"
        hours > 0 -> "${hours}h"
        minutes > 0 -> "${minutes}m"
        else -> "<1m"
    }
}

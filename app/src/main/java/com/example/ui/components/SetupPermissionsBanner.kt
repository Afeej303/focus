package com.example.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.WarningAmber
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
import com.example.ui.state.SetupPermissionPromptState
import com.example.ui.theme.VesperOnPrimary
import com.example.ui.theme.VesperOnSurface
import com.example.ui.theme.VesperOnSurfaceVariant
import com.example.ui.theme.VesperPrimary
import com.example.ui.theme.VesperPrimaryContainer
import com.example.ui.theme.VesperSurfaceContainer
import com.example.ui.theme.VesperSurfaceContainerLow

/**
 * Unified setup permissions banner displayed across all app screens:
 * - When any required core permission (Overlay, Accessibility Guard, Usage Access, or
 *   Automatic Date & Time) is missing, prompts the user to enable permissions (and notes
 *   Alarms & reminders as recommended if off).
 * - When all 4 required core permissions are granted but Uninstall protection (Device Admin)
 *   is off, prompts the user to enable Uninstall protection.
 * - When all required permissions and Uninstall protection are active but Alarms & reminders
 *   is off, shows a recommended prompt ("ends the lock on time").
 * - Renders nothing once everything is enabled.
 */
@Composable
fun SetupPermissionsBanner(
    promptState: SetupPermissionPromptState,
    onEnablePermissions: () -> Unit,
    onEnableUninstallProtection: () -> Unit,
    onEnableExactAlarm: () -> Unit = onEnablePermissions,
    modifier: Modifier = Modifier,
) {
    when (promptState) {
        SetupPermissionPromptState.AllEnabled -> Unit

        is SetupPermissionPromptState.MissingPermissions -> {
            val missingLabels = buildList {
                if (promptState.missingOverlay) add(stringResource(R.string.permissions_short_overlay))
                if (promptState.missingAccessibility) add(stringResource(R.string.permissions_short_accessibility))
                if (promptState.missingUsageAccess) add(stringResource(R.string.permissions_short_usage))
                if (promptState.missingAutoTime) add(stringResource(R.string.permissions_short_auto_time))
            }.joinToString(", ")

            PermissionPromptCard(
                title = stringResource(R.string.permissions_prompt_title),
                description = stringResource(
                    R.string.permissions_prompt_missing_desc,
                    promptState.missingCount,
                    missingLabels,
                ),
                footnote = if (promptState.exactAlarmRecommended) {
                    stringResource(R.string.permissions_recommended_exact_alarm_note)
                } else {
                    null
                },
                ctaLabel = stringResource(R.string.permissions_prompt_cta),
                icon = Icons.Outlined.WarningAmber,
                backgroundColor = VesperPrimaryContainer,
                cardTestTag = "setup_permissions_banner",
                buttonTestTag = "setup_permissions_action_button",
                onActionClick = onEnablePermissions,
                modifier = modifier,
            )
        }

        is SetupPermissionPromptState.EnableUninstallProtection -> {
            PermissionPromptCard(
                title = stringResource(R.string.uninstall_protection_prompt_title),
                description = stringResource(R.string.uninstall_protection_prompt_desc),
                footnote = if (promptState.exactAlarmRecommended) {
                    stringResource(R.string.permissions_recommended_exact_alarm_note)
                } else {
                    null
                },
                ctaLabel = stringResource(R.string.permissions_prompt_cta),
                icon = Icons.Outlined.Security,
                backgroundColor = VesperSurfaceContainer,
                cardTestTag = "uninstall_protection_prompt_banner",
                buttonTestTag = "enable_uninstall_protection_prompt_button",
                onActionClick = onEnableUninstallProtection,
                modifier = modifier,
            )
        }

        SetupPermissionPromptState.RecommendedExactAlarm -> {
            PermissionPromptCard(
                title = stringResource(R.string.permissions_recommended_exact_alarm_title),
                description = stringResource(R.string.permissions_recommended_exact_alarm_desc),
                footnote = null,
                ctaLabel = stringResource(R.string.permissions_prompt_cta),
                icon = Icons.Outlined.Alarm,
                backgroundColor = VesperSurfaceContainer,
                cardTestTag = "recommended_exact_alarm_banner",
                buttonTestTag = "enable_recommended_exact_alarm_button",
                onActionClick = onEnableExactAlarm,
                modifier = modifier,
            )
        }
    }
}

@Composable
private fun PermissionPromptCard(
    title: String,
    description: String,
    footnote: String?,
    ctaLabel: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    backgroundColor: androidx.compose.ui.graphics.Color,
    cardTestTag: String,
    buttonTestTag: String,
    onActionClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .testTag(cardTestTag)
            .neuRaised(
                cornerRadius = 20.dp,
                backgroundColor = backgroundColor,
                depth = NeuDepth.RaisedSmall,
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .neuPressed(
                    cornerRadius = 10.dp,
                    backgroundColor = VesperSurfaceContainerLow,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = VesperPrimary,
                modifier = Modifier.size(20.dp),
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = VesperOnSurface,
            )
            Text(
                text = description,
                style = MaterialTheme.typography.labelSmall,
                color = VesperOnSurfaceVariant,
            )
            if (footnote != null) {
                Text(
                    text = footnote,
                    style = MaterialTheme.typography.labelSmall,
                    color = VesperPrimary,
                )
            }
        }

        Box(
            modifier = Modifier
                .testTag(buttonTestTag)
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
                    onClick = onActionClick,
                )
                .padding(horizontal = 14.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = ctaLabel,
                style = MaterialTheme.typography.labelSmall,
                color = VesperOnPrimary,
            )
        }
    }
}

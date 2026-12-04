package com.example.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.AllowedAppRuleEntity
import com.example.ui.components.NeuDepth
import com.example.ui.components.VesperToggleSwitch
import com.example.ui.components.iconForAppKey
import com.example.ui.components.neuPressed
import com.example.ui.components.neuRaised
import com.example.ui.state.VesperUiState
import com.example.ui.theme.VesperOnPrimary
import com.example.ui.theme.VesperOnSurface
import com.example.ui.theme.VesperOnSurfaceVariant
import com.example.ui.theme.VesperPrimary
import com.example.ui.theme.VesperSuccess
import com.example.ui.theme.VesperSurfaceContainer
import com.example.ui.theme.VesperSurfaceContainerLow

@Composable
fun FocusRulesScreen(
    uiState: VesperUiState,
    onToggleBlockNotifications: (Boolean) -> Unit,
    onToggleDimLockScreen: (Boolean) -> Unit,
    onToggleAutoStartSchedules: (Boolean) -> Unit,
    onToggleAppPermitted: (AllowedAppRuleEntity) -> Unit,
    onCycleAppMode: (AllowedAppRuleEntity) -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onToggleAntiBypassGuard: (Boolean) -> Unit = {},
    onRequestAccessibilityGuard: () -> Unit = {},
    onRequestUsageAccess: () -> Unit = {},
    onRequestAutoTimeSettings: () -> Unit = {},
    onOpenAppRules: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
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
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item(key = "rules_header") {
                Column {
                    Text(
                        text = stringResource(R.string.rules_title),
                        style = MaterialTheme.typography.headlineMedium,
                        color = VesperOnSurface,
                    )
                    Text(
                        text = stringResource(R.string.rules_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = VesperOnSurfaceVariant,
                    )
                }
            }

            item(key = "strictness_header") {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.rules_strictness_section),
                    style = MaterialTheme.typography.titleMedium,
                    color = VesperOnSurface,
                )
            }

            item(key = "strictness_cards") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OverlayPermissionStatusCard(
                        isGranted = uiState.hasOverlayPermission,
                        onGrantClick = onRequestOverlayPermission,
                    )
                    GuardPermissionStatusCard(
                        title = stringResource(R.string.rules_accessibility_guard_title),
                        subtitle = stringResource(
                            if (uiState.hasAccessibilityGuard) R.string.rules_accessibility_guard_granted
                            else R.string.rules_accessibility_guard_needed
                        ),
                        isGranted = uiState.hasAccessibilityGuard,
                        onEnableClick = onRequestAccessibilityGuard,
                        cardTag = "rules_accessibility_guard_card",
                        buttonTag = "enable_accessibility_guard_button",
                    )
                    GuardPermissionStatusCard(
                        title = stringResource(R.string.rules_usage_access_title),
                        subtitle = stringResource(
                            if (uiState.hasUsageAccessPermission) R.string.rules_usage_access_granted
                            else R.string.rules_usage_access_needed
                        ),
                        isGranted = uiState.hasUsageAccessPermission,
                        onEnableClick = onRequestUsageAccess,
                        cardTag = "rules_usage_access_card",
                        buttonTag = "enable_usage_access_button",
                    )
                    if (!uiState.hasAutoTimeEnabled) {
                        GuardPermissionStatusCard(
                            title = stringResource(R.string.rules_auto_time_title),
                            subtitle = stringResource(R.string.rules_auto_time_warning),
                            isGranted = false,
                            onEnableClick = onRequestAutoTimeSettings,
                            cardTag = "rules_auto_time_warning_card",
                            buttonTag = "enable_auto_time_button",
                        )
                    }
                    StrictnessToggleCard(
                        title = stringResource(R.string.rules_anti_bypass_toggle_title),
                        subtitle = stringResource(R.string.rules_anti_bypass_toggle_desc),
                        checked = uiState.preferences.antiBypassGuardEnabled,
                        onToggle = { onToggleAntiBypassGuard(!uiState.preferences.antiBypassGuardEnabled) },
                        testTag = "rule_anti_bypass_guard",
                    )
                    StrictnessToggleCard(
                        title = stringResource(R.string.rules_block_notifications),
                        subtitle = stringResource(R.string.rules_block_notifications_desc),
                        checked = uiState.preferences.blockNotifications,
                        onToggle = { onToggleBlockNotifications(!uiState.preferences.blockNotifications) },
                        testTag = "rule_block_notifications",
                    )
                    StrictnessToggleCard(
                        title = stringResource(R.string.rules_dim_lock_screen),
                        subtitle = stringResource(R.string.rules_dim_lock_screen_desc),
                        checked = uiState.preferences.dimLockScreen,
                        onToggle = { onToggleDimLockScreen(!uiState.preferences.dimLockScreen) },
                        testTag = "rule_dim_lock_screen",
                    )
                    StrictnessToggleCard(
                        title = stringResource(R.string.rules_auto_start),
                        subtitle = stringResource(R.string.rules_auto_start_desc),
                        checked = uiState.preferences.autoStartSchedules,
                        onToggle = { onToggleAutoStartSchedules(!uiState.preferences.autoStartSchedules) },
                        testTag = "rule_auto_start",
                    )
                }
            }

            item(key = "app_blocking_limits_card") {
                AppBlockingLimitsEntryCard(
                    activeRuleCount = uiState.packageRules.size,
                    pendingChangeCount = uiState.pendingAppRuleChanges.size,
                    onClick = onOpenAppRules,
                )
            }

            item(key = "app_allowlist_header") {
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.rules_app_allowlist),
                        style = MaterialTheme.typography.titleMedium,
                        color = VesperOnSurface,
                    )
                    Text(
                        text = stringResource(R.string.rules_permitted_badge, uiState.permittedAppRules.size),
                        style = MaterialTheme.typography.labelSmall,
                        color = VesperPrimary,
                    )
                }
            }

            items(
                items = uiState.allAppRules,
                key = { it.id },
            ) { rule ->
                AppPermissionRuleCard(
                    rule = rule,
                    onTogglePermitted = { onToggleAppPermitted(rule) },
                    onCycleMode = { onCycleAppMode(rule) },
                )
            }
        }
    }
}

@Composable
private fun OverlayPermissionStatusCard(
    isGranted: Boolean,
    onGrantClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("rules_overlay_permission_card")
            .neuRaised(
                cornerRadius = 20.dp,
                backgroundColor = VesperSurfaceContainer,
                depth = NeuDepth.RaisedSmall,
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = stringResource(R.string.overlay_permission_title),
                style = MaterialTheme.typography.bodyMedium,
                color = VesperOnSurface,
            )
            Text(
                text = stringResource(
                    if (isGranted) R.string.overlay_permission_granted_desc
                    else R.string.overlay_permission_needed_desc
                ),
                style = MaterialTheme.typography.labelSmall,
                color = VesperOnSurfaceVariant,
            )
        }

        if (isGranted) {
            Box(
                modifier = Modifier
                    .neuPressed(
                        cornerRadius = 999.dp,
                        backgroundColor = VesperSurfaceContainerLow,
                    )
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(
                    text = stringResource(R.string.overlay_permission_granted_badge),
                    style = MaterialTheme.typography.labelSmall,
                    color = VesperSuccess,
                )
            }
        } else {
            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .neuRaised(
                        cornerRadius = 999.dp,
                        backgroundColor = VesperPrimary,
                        depth = NeuDepth.RaisedSmall,
                    )
                    .clip(CircleShape)
                    .clickable(onClick = onGrantClick)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.overlay_permission_grant_cta),
                    style = MaterialTheme.typography.labelSmall,
                    color = VesperOnPrimary,
                )
            }
        }
    }
}

@Composable
private fun GuardPermissionStatusCard(
    title: String,
    subtitle: String,
    isGranted: Boolean,
    onEnableClick: () -> Unit,
    cardTag: String,
    buttonTag: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(cardTag)
            .neuRaised(
                cornerRadius = 20.dp,
                backgroundColor = VesperSurfaceContainer,
                depth = NeuDepth.RaisedSmall,
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = VesperOnSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = VesperOnSurfaceVariant,
            )
        }

        if (isGranted) {
            Box(
                modifier = Modifier
                    .neuPressed(
                        cornerRadius = 999.dp,
                        backgroundColor = VesperSurfaceContainerLow,
                    )
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(
                    text = stringResource(R.string.overlay_permission_granted_badge),
                    style = MaterialTheme.typography.labelSmall,
                    color = VesperSuccess,
                )
            }
        } else {
            Box(
                modifier = Modifier
                    .testTag(buttonTag)
                    .minimumInteractiveComponentSize()
                    .neuRaised(
                        cornerRadius = 999.dp,
                        backgroundColor = VesperPrimary,
                        depth = NeuDepth.RaisedSmall,
                    )
                    .clip(CircleShape)
                    .clickable(onClick = onEnableClick)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.rules_guard_enable_cta),
                    style = MaterialTheme.typography.labelSmall,
                    color = VesperOnPrimary,
                )
            }
        }
    }
}

@Composable
private fun StrictnessToggleCard(
    title: String,
    subtitle: String,
    checked: Boolean,
    onToggle: () -> Unit,
    testTag: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .neuRaised(
                cornerRadius = 20.dp,
                backgroundColor = VesperSurfaceContainer,
                depth = NeuDepth.RaisedSmall,
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = VesperOnSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = VesperOnSurfaceVariant,
            )
        }

        VesperToggleSwitch(
            checked = checked,
            onCheckedChange = onToggle,
            modifier = Modifier.testTag(testTag),
        )
    }
}

@Composable
private fun AppPermissionRuleCard(
    rule: AllowedAppRuleEntity,
    onTogglePermitted: () -> Unit,
    onCycleMode: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("rule_app_card_${rule.iconKey}")
            .neuRaised(
                cornerRadius = 20.dp,
                backgroundColor = VesperSurfaceContainer,
                depth = NeuDepth.RaisedSmall,
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(12.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = ripple(color = VesperPrimary),
                    onClick = onCycleMode,
                )
                .padding(end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .neuPressed(
                        cornerRadius = 8.dp,
                        backgroundColor = VesperSurfaceContainerLow,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = iconForAppKey(rule.iconKey),
                    contentDescription = rule.appName,
                    tint = if (rule.isPermitted) VesperPrimary else VesperOnSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }

            Column {
                Text(
                    text = rule.appName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (rule.isPermitted) VesperOnSurface else VesperOnSurfaceVariant,
                )
                Text(
                    text = rule.permissionMode,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (rule.isPermitted) VesperPrimary else VesperOnSurfaceVariant,
                )
            }
        }

        VesperToggleSwitch(
            checked = rule.isPermitted,
            onCheckedChange = onTogglePermitted,
            modifier = Modifier.testTag("rule_app_toggle_${rule.iconKey}"),
        )
    }
}

@Composable
private fun AppBlockingLimitsEntryCard(
    activeRuleCount: Int,
    pendingChangeCount: Int,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("rules_manage_app_rules_card")
            .neuRaised(
                cornerRadius = 20.dp,
                backgroundColor = VesperSurfaceContainer,
                depth = NeuDepth.RaisedSmall,
            )
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = stringResource(R.string.app_rules_title),
                style = MaterialTheme.typography.bodyMedium,
                color = VesperOnSurface,
            )
            Text(
                text = when {
                    pendingChangeCount > 0 -> stringResource(
                        R.string.rules_app_rules_summary_with_pending,
                        activeRuleCount,
                        pendingChangeCount,
                    )
                    activeRuleCount > 0 -> stringResource(
                        R.string.rules_app_rules_summary_active,
                        activeRuleCount,
                    )
                    else -> stringResource(R.string.rules_app_rules_summary_empty)
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (pendingChangeCount > 0) VesperPrimary else VesperOnSurfaceVariant,
            )
        }

        Box(
            modifier = Modifier
                .testTag("rules_open_app_rules_button")
                .minimumInteractiveComponentSize()
                .neuRaised(
                    cornerRadius = 999.dp,
                    backgroundColor = VesperPrimary,
                    depth = NeuDepth.RaisedSmall,
                )
                .clip(CircleShape)
                .clickable(onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.rules_app_rules_manage_cta),
                style = MaterialTheme.typography.labelSmall,
                color = VesperOnPrimary,
            )
        }
    }
}

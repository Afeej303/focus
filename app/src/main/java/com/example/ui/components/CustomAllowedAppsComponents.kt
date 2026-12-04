package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.data.AppRule
import com.example.data.AppRuleMode
import com.example.data.CustomAllowedAppEntity
import com.example.service.FocusGuardEvaluator
import com.example.service.InstalledLauncherApp
import com.example.ui.theme.VesperError
import com.example.ui.theme.VesperOnPrimary
import com.example.ui.theme.VesperOnSurface
import com.example.ui.theme.VesperOnSurfaceVariant
import com.example.ui.theme.VesperPrimary
import com.example.ui.theme.VesperSurfaceContainer
import com.example.ui.theme.VesperSurfaceContainerHigh
import com.example.ui.theme.VesperSurfaceContainerLow

@Composable
fun AddCustomAllowedAppButton(
    isTimeLockActive: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .testTag("add_custom_allowed_app_button")
            .minimumInteractiveComponentSize()
            .neuRaised(
                cornerRadius = 999.dp,
                backgroundColor = if (isTimeLockActive) VesperSurfaceContainerHigh else VesperPrimary,
                depth = NeuDepth.RaisedSmall,
            )
            .clip(CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(color = if (isTimeLockActive) VesperPrimary else VesperOnPrimary),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = if (isTimeLockActive) Icons.Filled.Lock else Icons.Filled.Add,
            contentDescription = null,
            tint = if (isTimeLockActive) VesperPrimary else VesperOnPrimary,
            modifier = Modifier.size(15.dp),
        )
        Text(
            text = stringResource(R.string.custom_allowlist_add_cta),
            style = MaterialTheme.typography.labelSmall,
            color = if (isTimeLockActive) VesperOnSurface else VesperOnPrimary,
        )
    }
}

@Composable
fun CustomAllowedAppManagementRow(
    app: CustomAllowedAppEntity,
    isOverriddenByBlockedRule: Boolean,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .testTag("custom_allowed_manage_row_${app.packageName}")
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
                .padding(end = 10.dp),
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
                    imageVector = Icons.Filled.Apps,
                    contentDescription = app.appName,
                    tint = if (isOverriddenByBlockedRule) VesperError else VesperPrimary,
                    modifier = Modifier.size(20.dp),
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = app.appName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = VesperOnSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (isOverriddenByBlockedRule) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.WarningAmber,
                            contentDescription = null,
                            tint = VesperError,
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = stringResource(R.string.custom_allowlist_blocked_conflict_short),
                            style = MaterialTheme.typography.labelSmall,
                            color = VesperError,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                    Text(
                        text = stringResource(R.string.custom_allowlist_custom_badge),
                        style = MaterialTheme.typography.labelSmall,
                        color = VesperPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .testTag("remove_custom_allowed_${app.packageName}")
                .minimumInteractiveComponentSize()
                .neuPressed(
                    cornerRadius = 999.dp,
                    backgroundColor = VesperSurfaceContainerLow,
                )
                .clip(CircleShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = ripple(color = VesperPrimary),
                    role = Role.Button,
                    onClick = onRemove,
                )
                .padding(horizontal = 12.dp, vertical = 7.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.custom_allowlist_remove_cta),
                style = MaterialTheme.typography.labelSmall,
                color = VesperOnSurfaceVariant,
            )
        }
    }
}

@Composable
fun CustomAllowedAppPickerDialog(
    installedApps: List<InstalledLauncherApp>,
    existingCustomPackages: Set<String>,
    packageRulesByPackage: Map<String, AppRule>,
    appBlockingEnabled: Boolean,
    isTimeLockActive: Boolean,
    onConfirmAdd: (InstalledLauncherApp) -> Unit,
    onDismiss: () -> Unit,
) {
    var searchQuery by remember { mutableStateOf("") }
    var selectedCandidate by remember { mutableStateOf<InstalledLauncherApp?>(null) }

    val availableApps = remember(installedApps, existingCustomPackages, searchQuery) {
        val query = searchQuery.trim()
        installedApps.filter { app ->
            app.packageName !in existingCustomPackages &&
                !FocusGuardEvaluator.isSettingsOrRestrictedSystemPackage(app.packageName) &&
                (query.isBlank() ||
                    app.appName.contains(query, ignoreCase = true) ||
                    app.packageName.contains(query, ignoreCase = true))
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .widthIn(max = 460.dp)
                .neuRaised(
                    cornerRadius = 28.dp,
                    backgroundColor = VesperSurfaceContainer,
                    depth = NeuDepth.Raised,
                )
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            val candidate = selectedCandidate
            if (candidate == null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.custom_allowlist_picker_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = VesperOnSurface,
                        )
                        Text(
                            text = stringResource(R.string.custom_allowlist_picker_subtitle),
                            style = MaterialTheme.typography.labelSmall,
                            color = VesperOnSurfaceVariant,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .neuRaised(
                                backgroundColor = VesperSurfaceContainerHigh,
                                depth = NeuDepth.RaisedSmall,
                                isCircle = true,
                            )
                            .clip(CircleShape)
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = stringResource(R.string.modal_close),
                            tint = VesperOnSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                if (isTimeLockActive) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .neuPressed(
                                cornerRadius = 14.dp,
                                backgroundColor = VesperSurfaceContainerLow,
                            )
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Lock,
                            contentDescription = null,
                            tint = VesperPrimary,
                            modifier = Modifier.size(15.dp),
                        )
                        Text(
                            text = stringResource(R.string.custom_allowlist_time_lock_notice),
                            style = MaterialTheme.typography.labelSmall,
                            color = VesperOnSurfaceVariant,
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .neuPressed(
                            cornerRadius = 16.dp,
                            backgroundColor = VesperSurfaceContainerLow,
                        )
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Search,
                        contentDescription = null,
                        tint = VesperOnSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                    Box(modifier = Modifier.weight(1f)) {
                        if (searchQuery.isEmpty()) {
                            Text(
                                text = stringResource(R.string.app_rules_search_hint),
                                style = MaterialTheme.typography.bodyMedium,
                                color = VesperOnSurfaceVariant,
                            )
                        }
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = VesperOnSurface),
                            cursorBrush = SolidColor(VesperPrimary),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("custom_allowlist_search_input"),
                        )
                    }
                }

                if (availableApps.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 20.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.app_rules_empty_state),
                            style = MaterialTheme.typography.bodyMedium,
                            color = VesperOnSurfaceVariant,
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp),
                        contentPadding = PaddingValues(vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(
                            items = availableApps,
                            key = { it.packageName },
                        ) { app ->
                            val existingRule = packageRulesByPackage[app.packageName]
                            val isBlockedRule = existingRule?.mode == AppRuleMode.BLOCKED
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("custom_allowlist_candidate_${app.packageName}")
                                    .neuRaised(
                                        cornerRadius = 16.dp,
                                        backgroundColor = VesperSurfaceContainerHigh,
                                        depth = NeuDepth.RaisedSmall,
                                    )
                                    .clip(RoundedCornerShape(16.dp))
                                    .clickable { selectedCandidate = app }
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = app.appName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = VesperOnSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = app.packageName,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = VesperOnSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (isBlockedRule) {
                                    Box(
                                        modifier = Modifier
                                            .background(VesperError.copy(alpha = 0.16f), CircleShape)
                                            .padding(horizontal = 10.dp, vertical = 4.dp),
                                    ) {
                                        Text(
                                            text = stringResource(R.string.app_rules_mode_blocked),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = VesperError,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                // Confirmation step before adding custom app to focus allowlist
                val candidateRule = packageRulesByPackage[candidate.packageName]
                val hasBlockedConflict = candidateRule?.mode == AppRuleMode.BLOCKED

                Text(
                    text = stringResource(R.string.custom_allowlist_confirm_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = VesperOnSurface,
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .neuPressed(
                            cornerRadius = 16.dp,
                            backgroundColor = VesperSurfaceContainerLow,
                        )
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = candidate.appName,
                        style = MaterialTheme.typography.bodyMedium,
                        color = VesperOnSurface,
                    )
                    Text(
                        text = candidate.packageName,
                        style = MaterialTheme.typography.labelSmall,
                        color = VesperOnSurfaceVariant,
                    )
                }

                Text(
                    text = stringResource(R.string.custom_allowlist_confirm_body, candidate.appName),
                    style = MaterialTheme.typography.bodySmall,
                    color = VesperOnSurfaceVariant,
                )

                if (hasBlockedConflict) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("custom_allowlist_blocked_warning")
                            .neuPressed(
                                cornerRadius = 16.dp,
                                backgroundColor = VesperSurfaceContainerLow,
                            )
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.WarningAmber,
                            contentDescription = null,
                            tint = VesperError,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = stringResource(
                                if (appBlockingEnabled) {
                                    R.string.custom_allowlist_blocked_conflict_warning
                                } else {
                                    R.string.custom_allowlist_blocked_conflict_paused_warning
                                },
                                candidate.appName,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = VesperError,
                        )
                    }
                }

                if (isTimeLockActive) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .neuPressed(
                                cornerRadius = 14.dp,
                                backgroundColor = VesperSurfaceContainerLow,
                            )
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Lock,
                            contentDescription = null,
                            tint = VesperPrimary,
                            modifier = Modifier.size(15.dp),
                        )
                        Text(
                            text = stringResource(R.string.custom_allowlist_time_lock_notice),
                            style = MaterialTheme.typography.labelSmall,
                            color = VesperPrimary,
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .neuRaised(
                                cornerRadius = 999.dp,
                                backgroundColor = VesperSurfaceContainerHigh,
                                depth = NeuDepth.RaisedSmall,
                            )
                            .clip(CircleShape)
                            .clickable { selectedCandidate = null }
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.custom_allowlist_back_cta),
                            style = MaterialTheme.typography.labelMedium,
                            color = VesperOnSurfaceVariant,
                        )
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .testTag("custom_allowlist_confirm_button")
                            .minimumInteractiveComponentSize()
                            .neuRaised(
                                cornerRadius = 999.dp,
                                backgroundColor = if (isTimeLockActive) VesperSurfaceContainerLow else VesperPrimary,
                                depth = NeuDepth.RaisedSmall,
                            )
                            .clip(CircleShape)
                            .clickable {
                                onConfirmAdd(candidate)
                                onDismiss()
                            }
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(
                                if (isTimeLockActive) R.string.time_lock_locked_cta
                                else R.string.custom_allowlist_confirm_cta,
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (isTimeLockActive) VesperOnSurfaceVariant else VesperOnPrimary,
                        )
                    }
                }
            }
        }
    }
}

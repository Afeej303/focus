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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.BlockedDomainEntity
import com.example.service.BrowserDetectionStatus
import com.example.service.WebGuardEngine
import com.example.ui.theme.VesperError
import com.example.ui.theme.VesperOnPrimary
import com.example.ui.theme.VesperOnSurface
import com.example.ui.theme.VesperOnSurfaceVariant
import com.example.ui.theme.VesperPrimary
import com.example.ui.theme.VesperSuccess
import com.example.ui.theme.VesperSurfaceContainer
import com.example.ui.theme.VesperSurfaceContainerLow

/**
 * Opt-in Website guard card displayed in Settings with active status, plain-language data-use
 * disclosure, Accessibility settings shortcut, Android 13+ restricted settings note, and
 * per-browser address bar detection status (boolean + last-detected time only, never URLs).
 */
@Composable
fun WebGuardSettingsCard(
    isWebGuardRunning: Boolean,
    isWebGuardEnabled: Boolean,
    installedBrowsers: List<Pair<String, String>>,
    browserDetectionStatus: Map<String, BrowserDetectionStatus>,
    nowMillis: Long,
    onOpenAccessibilitySettings: () -> Unit,
    blockInstalledWebApps: Boolean = true,
    isTimeLockActive: Boolean = false,
    onToggleBlockInstalledWebApps: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val active = isWebGuardRunning || isWebGuardEnabled

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("settings_web_guard_card")
            .neuRaised(
                cornerRadius = 20.dp,
                backgroundColor = VesperSurfaceContainer,
                depth = NeuDepth.RaisedSmall,
            )
            .padding(horizontal = 16.dp, vertical = 15.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
            ) {
                Icon(
                    imageVector = Icons.Filled.Language,
                    contentDescription = null,
                    tint = if (active) VesperSuccess else VesperPrimary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(R.string.settings_web_guard_title),
                    style = MaterialTheme.typography.bodyMedium,
                    color = VesperOnSurface,
                )
            }

            Box(
                modifier = Modifier
                    .testTag("settings_web_guard_status_badge")
                    .neuPressed(
                        cornerRadius = 999.dp,
                        backgroundColor = VesperSurfaceContainerLow,
                    )
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text(
                    text = stringResource(
                        if (active) R.string.settings_web_guard_status_on
                        else R.string.settings_web_guard_status_off,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (active) VesperSuccess else VesperOnSurfaceVariant,
                )
            }
        }

        Text(
            text = stringResource(R.string.settings_web_guard_disclosure),
            style = MaterialTheme.typography.labelSmall,
            color = VesperOnSurfaceVariant,
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .neuPressed(
                    cornerRadius = 14.dp,
                    backgroundColor = VesperSurfaceContainerLow,
                )
                .padding(horizontal = 12.dp, vertical = 9.dp),
        ) {
            Text(
                text = stringResource(R.string.settings_web_guard_restricted_note),
                style = MaterialTheme.typography.labelSmall,
                color = VesperOnSurfaceVariant,
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("enable_web_guard_button")
                .minimumInteractiveComponentSize()
                .neuRaised(
                    cornerRadius = 999.dp,
                    backgroundColor = if (active) VesperSurfaceContainer else VesperPrimary,
                    depth = NeuDepth.RaisedSmall,
                )
                .clip(CircleShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = ripple(color = if (active) VesperPrimary else VesperOnPrimary),
                    role = Role.Button,
                    onClick = onOpenAccessibilitySettings,
                )
                .padding(horizontal = 16.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.settings_web_guard_open_accessibility_cta),
                style = MaterialTheme.typography.labelSmall,
                color = if (active) VesperPrimary else VesperOnPrimary,
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .neuPressed(
                    cornerRadius = 16.dp,
                    backgroundColor = VesperSurfaceContainerLow,
                )
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                text = stringResource(R.string.settings_web_guard_browsers_header),
                style = MaterialTheme.typography.labelSmall,
                color = VesperOnSurface,
            )
            if (installedBrowsers.isEmpty()) {
                Text(
                    text = stringResource(R.string.settings_web_guard_no_browsers),
                    style = MaterialTheme.typography.labelSmall,
                    color = VesperOnSurfaceVariant,
                )
            } else {
                installedBrowsers.forEach { (pkg, label) ->
                    val status = browserDetectionStatus[pkg]
                    val lineText = if (status?.addressBarDetected == true && status.lastDetectedAtMillis != null) {
                        val rel = formatRelativeDetectionTime(
                            lastDetectedMillis = status.lastDetectedAtMillis,
                            nowMillis = nowMillis,
                        )
                        stringResource(R.string.settings_web_guard_browser_detected, label, rel)
                    } else {
                        stringResource(R.string.settings_web_guard_browser_not_detected, label)
                    }
                    Text(
                        text = lineText,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (status?.addressBarDetected == true) VesperSuccess else VesperOnSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("browser_detection_line_$pkg"),
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("settings_block_installed_web_apps_row")
                .neuPressed(
                    cornerRadius = 16.dp,
                    backgroundColor = VesperSurfaceContainerLow,
                )
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Text(
                        text = stringResource(R.string.settings_block_installed_web_apps_title),
                        style = MaterialTheme.typography.bodySmall,
                        color = VesperOnSurface,
                    )
                    if (isTimeLockActive && blockInstalledWebApps) {
                        Icon(
                            imageVector = Icons.Filled.Lock,
                            contentDescription = stringResource(R.string.time_lock_locked_cd),
                            tint = VesperPrimary,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.settings_block_installed_web_apps_desc),
                    style = MaterialTheme.typography.labelSmall,
                    color = VesperOnSurfaceVariant,
                )
            }

            VesperToggleSwitch(
                checked = blockInstalledWebApps,
                onCheckedChange = { onToggleBlockInstalledWebApps(!blockInstalledWebApps) },
                modifier = Modifier.testTag("settings_block_installed_web_apps_toggle"),
            )
        }
    }
}

@Composable
private fun formatRelativeDetectionTime(
    lastDetectedMillis: Long,
    nowMillis: Long,
): String {
    val diffMillis = (nowMillis - lastDetectedMillis).coerceAtLeast(0L)
    val diffMinutes = diffMillis / 60_000L
    return when {
        diffMinutes < 1L -> stringResource(R.string.settings_web_guard_just_now)
        diffMinutes < 60L -> stringResource(R.string.settings_web_guard_minutes_ago, diffMinutes.toInt())
        diffMinutes < 24L * 60L -> stringResource(R.string.settings_web_guard_hours_ago, (diffMinutes / 60L).toInt())
        else -> stringResource(R.string.settings_web_guard_days_ago, (diffMinutes / (24L * 60L)).toInt())
    }
}

@Composable
fun WebGuardDisabledHintRow(
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .testTag("web_guard_off_hint_banner")
            .neuPressed(
                cornerRadius = 14.dp,
                backgroundColor = VesperSurfaceContainerLow,
            )
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onOpenSettings)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = Icons.Filled.Info,
            contentDescription = null,
            tint = VesperPrimary,
            modifier = Modifier.size(15.dp),
        )
        Text(
            text = stringResource(R.string.web_guard_off_hint),
            style = MaterialTheme.typography.labelSmall,
            color = VesperOnSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = stringResource(R.string.web_guard_off_hint_cta),
            style = MaterialTheme.typography.labelSmall,
            color = VesperPrimary,
        )
    }
}

@Composable
fun BlockedWebsiteInputCard(
    onAddDomain: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var domainInput by remember { mutableStateOf("") }
    var invalidError by remember { mutableStateOf(false) }

    val submitDomain: () -> Unit = {
        val normalized = WebGuardEngine.normalizeDomainInput(domainInput)
        if (normalized != null) {
            invalidError = false
            onAddDomain(normalized)
            domainInput = ""
        } else if (domainInput.isNotBlank()) {
            invalidError = true
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .neuPressed(
                        cornerRadius = 18.dp,
                        backgroundColor = VesperSurfaceContainerLow,
                    )
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Language,
                    contentDescription = null,
                    tint = VesperOnSurfaceVariant,
                    modifier = Modifier.size(17.dp),
                )
                Box(modifier = Modifier.weight(1f)) {
                    if (domainInput.isEmpty()) {
                        Text(
                            text = stringResource(R.string.blocked_websites_input_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            color = VesperOnSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = domainInput,
                        onValueChange = {
                            domainInput = it
                            if (invalidError) invalidError = false
                        },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = VesperOnSurface),
                        cursorBrush = SolidColor(VesperPrimary),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(onDone = { submitDomain() }),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("blocked_domain_input"),
                    )
                }
            }

            Row(
                modifier = Modifier
                    .testTag("add_blocked_domain_button")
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
                        onClick = submitDomain,
                    )
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Add,
                    contentDescription = null,
                    tint = VesperOnPrimary,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = stringResource(R.string.blocked_websites_add_cta),
                    style = MaterialTheme.typography.labelSmall,
                    color = VesperOnPrimary,
                )
            }
        }

        if (invalidError) {
            Text(
                text = stringResource(R.string.blocked_websites_invalid_domain),
                style = MaterialTheme.typography.labelSmall,
                color = VesperError,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

@Composable
fun BlockedDomainManagementRow(
    entity: BlockedDomainEntity,
    isTimeLockActive: Boolean,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .testTag("blocked_domain_row_${entity.domain}")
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
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.Language,
                contentDescription = null,
                tint = VesperError,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = entity.domain,
                style = MaterialTheme.typography.bodyMedium,
                color = VesperOnSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Row(
            modifier = Modifier
                .testTag("remove_blocked_domain_${entity.domain}")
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
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (isTimeLockActive) {
                Icon(
                    imageVector = Icons.Filled.Lock,
                    contentDescription = stringResource(R.string.time_lock_locked_cd),
                    tint = VesperPrimary,
                    modifier = Modifier.size(13.dp),
                )
            }
            Text(
                text = stringResource(R.string.blocked_websites_remove_cta),
                style = MaterialTheme.typography.labelSmall,
                color = VesperOnSurfaceVariant,
            )
        }
    }
}

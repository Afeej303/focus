package com.example.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.service.SettingsProtection
import com.example.service.TimeLockEngine
import com.example.service.TimeLockMode
import com.example.service.TimeLockPrerequisiteFailure
import com.example.service.TimeLockState
import com.example.ui.theme.VesperError
import com.example.ui.theme.VesperOnPrimary
import com.example.ui.theme.VesperOnSurface
import com.example.ui.theme.VesperOnSurfaceVariant
import com.example.ui.theme.VesperPrimary
import com.example.ui.theme.VesperSurfaceContainer
import com.example.ui.theme.VesperSurfaceContainerLow

@Composable
fun TimeLockNoticeBanner(
    message: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    bannerTestTag: String = "time_lock_notice_banner",
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .testTag(bannerTestTag)
            .neuPressed(
                cornerRadius = 18.dp,
                backgroundColor = VesperSurfaceContainerLow,
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Filled.Lock,
            contentDescription = null,
            tint = VesperPrimary,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = message,
            style = MaterialTheme.typography.labelSmall,
            color = VesperOnSurface,
            modifier = Modifier.weight(1f),
        )
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.Close,
                contentDescription = stringResource(R.string.close_action),
                tint = VesperOnSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
fun TimeLockCard(
    timeLockState: TimeLockState,
    effectiveNowMillis: Long,
    onEnableClick: () -> Unit,
    onExtendClick: () -> Unit,
    onUnlockClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isActive = TimeLockEngine.isActive(timeLockState, effectiveNowMillis)
    val remainingLabel = remember(timeLockState, effectiveNowMillis) {
        TimeLockEngine.formatDurationRemaining(
            TimeLockEngine.remainingLockMillis(timeLockState, effectiveNowMillis),
        )
    }
    val modeLabel = when (timeLockState.mode) {
        TimeLockMode.PASSWORD -> stringResource(R.string.time_lock_mode_password)
        TimeLockMode.NO_EARLY_UNLOCK -> stringResource(R.string.time_lock_mode_no_early_unlock)
        TimeLockMode.OFF -> stringResource(R.string.time_lock_off_badge)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("time_lock_card")
            .neuRaised(
                cornerRadius = 22.dp,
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
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .neuPressed(
                            cornerRadius = 12.dp,
                            backgroundColor = VesperSurfaceContainerLow,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (isActive) Icons.Filled.Lock else Icons.Filled.LockOpen,
                        contentDescription = stringResource(R.string.time_lock_title),
                        tint = if (isActive) VesperPrimary else VesperOnSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.time_lock_title),
                        style = MaterialTheme.typography.bodyMedium,
                        color = VesperOnSurface,
                    )
                    Text(
                        text = if (isActive) {
                            stringResource(R.string.time_lock_active_subtitle, remainingLabel, modeLabel)
                        } else {
                            stringResource(R.string.time_lock_inactive_subtitle)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isActive) VesperPrimary else VesperOnSurfaceVariant,
                    )
                }
            }

            if (!isActive) {
                Box(
                    modifier = Modifier
                        .testTag("time_lock_enable_button")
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
                        text = stringResource(R.string.time_lock_enable_cta),
                        style = MaterialTheme.typography.labelSmall,
                        color = VesperOnPrimary,
                    )
                }
            }
        }

        if (isActive) {
            val isSettingsProtected = timeLockState.settingsProtection != SettingsProtection.NONE
            val settingsProtectionTextRes = when (timeLockState.settingsProtection) {
                SettingsProtection.TARGETED -> R.string.time_lock_card_settings_targeted
                SettingsProtection.FULL -> R.string.time_lock_card_settings_full
                SettingsProtection.NONE -> R.string.time_lock_card_settings_none
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("time_lock_card_settings_lock_status")
                    .neuPressed(
                        cornerRadius = 14.dp,
                        backgroundColor = VesperSurfaceContainerLow,
                    )
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = if (isSettingsProtected) Icons.Filled.Lock else Icons.Filled.LockOpen,
                    contentDescription = null,
                    tint = if (isSettingsProtected) VesperPrimary else VesperError,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = stringResource(settingsProtectionTextRes),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isSettingsProtected) VesperOnSurface else VesperError,
                )
            }

            Text(
                text = stringResource(R.string.time_lock_active_policy_note),
                style = MaterialTheme.typography.labelSmall,
                color = VesperOnSurfaceVariant,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .testTag("time_lock_extend_button")
                        .minimumInteractiveComponentSize()
                        .neuRaised(
                            cornerRadius = 16.dp,
                            backgroundColor = VesperSurfaceContainer,
                            depth = NeuDepth.RaisedSmall,
                        )
                        .clip(RoundedCornerShape(16.dp))
                        .clickable(onClick = onExtendClick)
                        .padding(vertical = 11.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.time_lock_extend_cta),
                        style = MaterialTheme.typography.labelSmall,
                        color = VesperPrimary,
                    )
                }

                if (timeLockState.mode == TimeLockMode.PASSWORD) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .testTag("time_lock_unlock_button")
                            .minimumInteractiveComponentSize()
                            .neuRaised(
                                cornerRadius = 16.dp,
                                backgroundColor = VesperSurfaceContainer,
                                depth = NeuDepth.RaisedSmall,
                            )
                            .clip(RoundedCornerShape(16.dp))
                            .clickable(onClick = onUnlockClick)
                            .padding(vertical = 11.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.time_lock_early_unlock_cta),
                            style = MaterialTheme.typography.labelSmall,
                            color = VesperOnSurface,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TimeLockSetupDialog(
    onDismiss: () -> Unit,
    onActivatePassword: (durationDays: Int, password: String, settingsProtection: SettingsProtection) -> Unit,
    onActivateNoEarlyUnlock: (durationDays: Int, settingsProtection: SettingsProtection) -> Unit,
    isTimeLockActive: Boolean = false,
    isAutoTimeEnabled: Boolean = true,
    isAccessibilityServiceRunning: Boolean = true,
    isWebGuardServiceRunning: Boolean = true,
    onOpenAccessibilitySettings: () -> Unit = {},
) {
    if (isTimeLockActive) return
    var selectedDays by remember { mutableIntStateOf(7) }
    var selectedMode by remember { mutableStateOf(TimeLockMode.PASSWORD) }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var settingsProtection by remember { mutableStateOf(SettingsProtection.TARGETED) }
    var validationError by remember { mutableStateOf<String?>(null) }

    val prereqFailure = TimeLockEngine.checkActivationPrerequisites(
        autoTimeEnabled = isAutoTimeEnabled,
        accessibilityRunning = isAccessibilityServiceRunning,
        settingsProtection = settingsProtection,
        webGuardRunning = isWebGuardServiceRunning,
    )
    val canStartLock = prereqFailure == null
    val prereqMessage = when (prereqFailure) {
        TimeLockPrerequisiteFailure.BOTH_MISSING -> stringResource(R.string.time_lock_prereq_both_missing)
        TimeLockPrerequisiteFailure.AUTO_TIME_OFF -> stringResource(R.string.time_lock_prereq_auto_time_off)
        TimeLockPrerequisiteFailure.ACCESSIBILITY_NOT_RUNNING -> stringResource(R.string.time_lock_prereq_accessibility_off)
        TimeLockPrerequisiteFailure.WEB_GUARD_NOT_RUNNING -> stringResource(R.string.time_lock_prereq_web_guard_off)
        null -> null
    }

    val dayPresets = listOf(1, 3, 7, 14, 30, 60, 90)
    val shortError = stringResource(R.string.time_lock_password_too_short, TimeLockEngine.MIN_PASSWORD_LENGTH)
    val mismatchError = stringResource(R.string.time_lock_password_mismatch)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .widthIn(max = 460.dp)
                .testTag("time_lock_setup_dialog")
                .neuRaised(
                    cornerRadius = 28.dp,
                    backgroundColor = VesperSurfaceContainer,
                    depth = NeuDepth.Raised,
                )
                .verticalScroll(rememberScrollState())
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.time_lock_setup_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = VesperOnSurface,
                    )
                    Text(
                        text = stringResource(R.string.time_lock_setup_subtitle),
                        style = MaterialTheme.typography.labelSmall,
                        color = VesperOnSurfaceVariant,
                    )
                }
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .neuRaised(
                            cornerRadius = 20.dp,
                            backgroundColor = VesperSurfaceContainer,
                            depth = NeuDepth.RaisedSmall,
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

            // Duration selector (1 - 90 days)
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.time_lock_duration_label),
                        style = MaterialTheme.typography.labelMedium,
                        color = VesperOnSurfaceVariant,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        SmallRoundStepper(
                            icon = Icons.Filled.Remove,
                            contentDescription = stringResource(R.string.time_lock_decrease_days_cd),
                            onClick = {
                                selectedDays = (selectedDays - 1).coerceAtLeast(TimeLockEngine.MIN_DURATION_DAYS)
                            },
                            testTag = "time_lock_days_decrease",
                        )
                        Text(
                            text = stringResource(R.string.time_lock_days_value, selectedDays),
                            style = MaterialTheme.typography.titleMedium,
                            color = VesperPrimary,
                        )
                        SmallRoundStepper(
                            icon = Icons.Filled.Add,
                            contentDescription = stringResource(R.string.time_lock_increase_days_cd),
                            onClick = {
                                selectedDays = (selectedDays + 1).coerceAtMost(TimeLockEngine.MAX_DURATION_DAYS)
                            },
                            testTag = "time_lock_days_increase",
                        )
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    dayPresets.forEach { days ->
                        val isSelected = selectedDays == days
                        Box(
                            modifier = Modifier
                                .then(
                                    if (isSelected) {
                                        Modifier.neuPressed(999.dp, VesperSurfaceContainerLow)
                                    } else {
                                        Modifier.neuRaised(999.dp, VesperSurfaceContainer, NeuDepth.RaisedSmall)
                                    },
                                )
                                .clip(CircleShape)
                                .clickable { selectedDays = days }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                        ) {
                            Text(
                                text = "${days}d",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isSelected) VesperPrimary else VesperOnSurfaceVariant,
                            )
                        }
                    }
                }
            }

            // Mode selector: Password vs No early unlock
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ModePillButton(
                    label = stringResource(R.string.time_lock_mode_password),
                    selected = selectedMode == TimeLockMode.PASSWORD,
                    onClick = {
                        selectedMode = TimeLockMode.PASSWORD
                        validationError = null
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("time_lock_mode_password"),
                )
                ModePillButton(
                    label = stringResource(R.string.time_lock_mode_no_early_unlock),
                    selected = selectedMode == TimeLockMode.NO_EARLY_UNLOCK,
                    onClick = {
                        selectedMode = TimeLockMode.NO_EARLY_UNLOCK
                        validationError = null
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("time_lock_mode_no_early"),
                )
            }

            if (selectedMode == TimeLockMode.PASSWORD) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    NeumorphicPasswordInput(
                        value = password,
                        onValueChange = {
                            password = it
                            validationError = null
                        },
                        placeholder = stringResource(R.string.time_lock_password_hint),
                        testTag = "time_lock_password_input",
                    )
                    NeumorphicPasswordInput(
                        value = confirmPassword,
                        onValueChange = {
                            confirmPassword = it
                            validationError = null
                        },
                        placeholder = stringResource(R.string.time_lock_confirm_password_hint),
                        testTag = "time_lock_confirm_password_input",
                    )
                    Text(
                        text = stringResource(R.string.time_lock_password_lockout_note),
                        style = MaterialTheme.typography.labelSmall,
                        color = VesperOnSurfaceVariant,
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .neuPressed(16.dp, VesperSurfaceContainerLow)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                ) {
                    Text(
                        text = stringResource(R.string.time_lock_no_early_unlock_warning, selectedDays),
                        style = MaterialTheme.typography.labelSmall,
                        color = VesperError,
                    )
                }
            }

            // Settings protection 3-option selector (TARGETED default, FULL, NONE)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("time_lock_setup_settings_protection_group"),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.time_lock_setup_settings_section_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = VesperOnSurfaceVariant,
                )

                SettingsProtectionOptionRow(
                    label = stringResource(R.string.time_lock_setup_settings_targeted),
                    selected = settingsProtection == SettingsProtection.TARGETED,
                    onClick = { settingsProtection = SettingsProtection.TARGETED },
                    testTag = "time_lock_setup_settings_targeted",
                )

                SettingsProtectionOptionRow(
                    label = stringResource(R.string.time_lock_setup_settings_full),
                    selected = settingsProtection == SettingsProtection.FULL,
                    onClick = { settingsProtection = SettingsProtection.FULL },
                    testTag = "time_lock_setup_settings_full",
                    supportingText = if (settingsProtection == SettingsProtection.FULL) {
                        stringResource(R.string.time_lock_setup_settings_notice_body)
                    } else {
                        null
                    },
                )

                SettingsProtectionOptionRow(
                    label = stringResource(R.string.time_lock_setup_settings_none),
                    selected = settingsProtection == SettingsProtection.NONE,
                    onClick = { settingsProtection = SettingsProtection.NONE },
                    testTag = "time_lock_setup_settings_none",
                    supportingText = if (settingsProtection == SettingsProtection.NONE) {
                        stringResource(R.string.time_lock_setup_settings_none_warning)
                    } else {
                        null
                    },
                    isSupportingWarning = true,
                    supportingTestTag = "time_lock_setup_settings_none_warning",
                )
            }

            if (prereqMessage != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("time_lock_setup_prereq_notice")
                        .neuPressed(16.dp, VesperSurfaceContainerLow)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = prereqMessage,
                        style = MaterialTheme.typography.labelSmall,
                        color = VesperError,
                    )
                    if (prereqFailure == TimeLockPrerequisiteFailure.WEB_GUARD_NOT_RUNNING) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .testTag("time_lock_setup_switch_to_full")
                                    .minimumInteractiveComponentSize()
                                    .neuRaised(999.dp, VesperPrimary, NeuDepth.RaisedSmall)
                                    .clip(CircleShape)
                                    .clickable { settingsProtection = SettingsProtection.FULL }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = stringResource(R.string.time_lock_prereq_switch_to_full_cta),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = VesperOnPrimary,
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .testTag("time_lock_setup_open_web_guard_settings")
                                    .minimumInteractiveComponentSize()
                                    .neuRaised(999.dp, VesperSurfaceContainer, NeuDepth.RaisedSmall)
                                    .clip(CircleShape)
                                    .clickable(onClick = onOpenAccessibilitySettings)
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = stringResource(R.string.settings_web_guard_open_accessibility_cta),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = VesperOnSurface,
                                )
                            }
                        }
                    }
                }
            }

            if (validationError != null) {
                Text(
                    text = validationError!!,
                    style = MaterialTheme.typography.labelSmall,
                    color = VesperError,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .neuRaised(18.dp, VesperSurfaceContainer, NeuDepth.RaisedSmall)
                        .clip(RoundedCornerShape(18.dp))
                        .clickable(onClick = onDismiss)
                        .padding(vertical = 13.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.close_action),
                        style = MaterialTheme.typography.labelLarge,
                        color = VesperOnSurfaceVariant,
                    )
                }

                Box(
                    modifier = Modifier
                        .weight(1.4f)
                        .testTag("time_lock_confirm_activate")
                        .minimumInteractiveComponentSize()
                        .then(
                            if (canStartLock) {
                                Modifier.neuRaised(18.dp, VesperPrimary, NeuDepth.RaisedSmall)
                            } else {
                                Modifier.neuPressed(18.dp, VesperSurfaceContainerLow)
                            },
                        )
                        .clip(RoundedCornerShape(18.dp))
                        .clickable(enabled = canStartLock) {
                            if (selectedMode == TimeLockMode.PASSWORD) {
                                when {
                                    password.length < TimeLockEngine.MIN_PASSWORD_LENGTH -> {
                                        validationError = shortError
                                    }
                                    password != confirmPassword -> {
                                        validationError = mismatchError
                                    }
                                    else -> {
                                        onActivatePassword(selectedDays, password, settingsProtection)
                                        onDismiss()
                                    }
                                }
                            } else {
                                onActivateNoEarlyUnlock(selectedDays, settingsProtection)
                                onDismiss()
                            }
                        }
                        .padding(vertical = 13.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.time_lock_activate_cta),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (canStartLock) VesperOnPrimary else VesperOnSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
fun TimeLockExtendDialog(
    onDismiss: () -> Unit,
    onConfirmExtend: (additionalDays: Int) -> Unit,
) {
    var additionalDays by remember { mutableIntStateOf(7) }
    val presets = listOf(1, 3, 7, 14, 30)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .widthIn(max = 420.dp)
                .neuRaised(28.dp, VesperSurfaceContainer, NeuDepth.Raised)
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = stringResource(R.string.time_lock_extend_title),
                style = MaterialTheme.typography.titleLarge,
                color = VesperOnSurface,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                presets.forEach { d ->
                    val selected = additionalDays == d
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .then(
                                if (selected) Modifier.neuPressed(14.dp, VesperSurfaceContainerLow)
                                else Modifier.neuRaised(14.dp, VesperSurfaceContainer, NeuDepth.RaisedSmall),
                            )
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { additionalDays = d }
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "+${d}d",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (selected) VesperPrimary else VesperOnSurfaceVariant,
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .neuRaised(18.dp, VesperSurfaceContainer, NeuDepth.RaisedSmall)
                        .clip(RoundedCornerShape(18.dp))
                        .clickable(onClick = onDismiss)
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.close_action),
                        style = MaterialTheme.typography.labelLarge,
                        color = VesperOnSurfaceVariant,
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1.3f)
                        .minimumInteractiveComponentSize()
                        .neuRaised(18.dp, VesperPrimary, NeuDepth.RaisedSmall)
                        .clip(RoundedCornerShape(18.dp))
                        .clickable {
                            onConfirmExtend(additionalDays)
                            onDismiss()
                        }
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.time_lock_extend_confirm_cta, additionalDays),
                        style = MaterialTheme.typography.labelLarge,
                        color = VesperOnPrimary,
                    )
                }
            }
        }
    }
}

@Composable
fun TimeLockEarlyUnlockDialog(
    timeLockState: TimeLockState,
    effectiveNowMillis: Long,
    feedbackMessage: String?,
    onDismiss: () -> Unit,
    onSubmitPassword: (String) -> Unit,
) {
    var candidate by remember { mutableStateOf("") }
    val isLockedOut = TimeLockEngine.isInPasswordLockout(timeLockState, effectiveNowMillis)
    val lockoutWait = TimeLockEngine.formatDurationRemaining(
        TimeLockEngine.remainingLockoutMillis(timeLockState, effectiveNowMillis),
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .widthIn(max = 440.dp)
                .testTag("time_lock_unlock_dialog")
                .neuRaised(28.dp, VesperSurfaceContainer, NeuDepth.Raised)
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = stringResource(R.string.time_lock_early_unlock_title),
                style = MaterialTheme.typography.titleLarge,
                color = VesperOnSurface,
            )

            if (isLockedOut) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .neuPressed(16.dp, VesperSurfaceContainerLow)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                ) {
                    Text(
                        text = stringResource(R.string.time_lock_locked_out_error, lockoutWait),
                        style = MaterialTheme.typography.labelSmall,
                        color = VesperError,
                    )
                }
            } else {
                NeumorphicPasswordInput(
                    value = candidate,
                    onValueChange = { candidate = it },
                    placeholder = stringResource(R.string.time_lock_enter_password_hint),
                    testTag = "time_lock_unlock_password_input",
                )
            }

            if (feedbackMessage != null) {
                Text(
                    text = feedbackMessage,
                    style = MaterialTheme.typography.labelSmall,
                    color = VesperError,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .neuRaised(18.dp, VesperSurfaceContainer, NeuDepth.RaisedSmall)
                        .clip(RoundedCornerShape(18.dp))
                        .clickable(onClick = onDismiss)
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.close_action),
                        style = MaterialTheme.typography.labelLarge,
                        color = VesperOnSurfaceVariant,
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1.3f)
                        .testTag("time_lock_submit_unlock")
                        .minimumInteractiveComponentSize()
                        .neuRaised(
                            cornerRadius = 18.dp,
                            backgroundColor = if (isLockedOut || candidate.isEmpty()) VesperSurfaceContainer else VesperPrimary,
                            depth = NeuDepth.RaisedSmall,
                        )
                        .clip(RoundedCornerShape(18.dp))
                        .clickable(enabled = !isLockedOut && candidate.isNotEmpty()) {
                            onSubmitPassword(candidate)
                        }
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.time_lock_unlock_cta),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (isLockedOut || candidate.isEmpty()) VesperOnSurfaceVariant else VesperOnPrimary,
                    )
                }
            }
        }
    }
}

@Composable
fun DisableUninstallProtectionDialog(
    timeLockState: TimeLockState,
    effectiveNowMillis: Long,
    feedbackMessage: String?,
    onDismiss: () -> Unit,
    onSubmitPassword: (String) -> Unit,
) {
    var candidate by remember { mutableStateOf("") }
    val isLockedOut = TimeLockEngine.isInPasswordLockout(timeLockState, effectiveNowMillis)
    val lockoutWait = TimeLockEngine.formatDurationRemaining(
        TimeLockEngine.remainingLockoutMillis(timeLockState, effectiveNowMillis),
    )
    val remainingLock = TimeLockEngine.formatDurationRemaining(
        TimeLockEngine.remainingLockMillis(timeLockState, effectiveNowMillis),
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .widthIn(max = 440.dp)
                .testTag("disable_admin_password_dialog")
                .neuRaised(28.dp, VesperSurfaceContainer, NeuDepth.Raised)
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.settings_uninstall_protection_disable_dialog_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = VesperOnSurface,
                )
                Text(
                    text = stringResource(
                        R.string.settings_uninstall_protection_disable_dialog_body,
                        remainingLock,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = VesperOnSurfaceVariant,
                )
            }

            if (isLockedOut) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .neuPressed(16.dp, VesperSurfaceContainerLow)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                ) {
                    Text(
                        text = stringResource(R.string.time_lock_locked_out_error, lockoutWait),
                        style = MaterialTheme.typography.labelSmall,
                        color = VesperError,
                    )
                }
            } else {
                NeumorphicPasswordInput(
                    value = candidate,
                    onValueChange = { candidate = it },
                    placeholder = stringResource(R.string.time_lock_enter_password_hint),
                    testTag = "disable_admin_password_input",
                )
            }

            if (feedbackMessage != null) {
                Text(
                    text = feedbackMessage,
                    style = MaterialTheme.typography.labelSmall,
                    color = VesperError,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .neuRaised(18.dp, VesperSurfaceContainer, NeuDepth.RaisedSmall)
                        .clip(RoundedCornerShape(18.dp))
                        .clickable(onClick = onDismiss)
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.close_action),
                        style = MaterialTheme.typography.labelLarge,
                        color = VesperOnSurfaceVariant,
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1.3f)
                        .testTag("disable_admin_submit_button")
                        .minimumInteractiveComponentSize()
                        .neuRaised(
                            cornerRadius = 18.dp,
                            backgroundColor = if (isLockedOut || candidate.isEmpty()) VesperSurfaceContainer else VesperPrimary,
                            depth = NeuDepth.RaisedSmall,
                        )
                        .clip(RoundedCornerShape(18.dp))
                        .clickable(enabled = !isLockedOut && candidate.isNotEmpty()) {
                            onSubmitPassword(candidate)
                        }
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.settings_uninstall_protection_disable_cta),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (isLockedOut || candidate.isEmpty()) VesperOnSurfaceVariant else VesperOnPrimary,
                    )
                }
            }
        }
    }
}

@Composable
private fun ModePillButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .then(
                if (selected) Modifier.neuPressed(14.dp, VesperSurfaceContainerLow)
                else Modifier.neuRaised(14.dp, VesperSurfaceContainer, NeuDepth.RaisedSmall),
            )
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) VesperPrimary else VesperOnSurfaceVariant,
        )
    }
}

@Composable
private fun NeumorphicPasswordInput(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    testTag: String,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .neuPressed(16.dp, VesperSurfaceContainerLow)
            .padding(horizontal = 14.dp, vertical = 13.dp),
    ) {
        if (value.isEmpty()) {
            Text(
                text = placeholder,
                style = MaterialTheme.typography.bodyMedium,
                color = VesperOnSurfaceVariant,
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = VesperOnSurface),
            cursorBrush = SolidColor(VesperPrimary),
            modifier = Modifier
                .fillMaxWidth()
                .testTag(testTag),
        )
    }
}

@Composable
private fun SmallRoundStepper(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    testTag: String,
) {
    Box(
        modifier = Modifier
            .testTag(testTag)
            .size(38.dp)
            .neuRaised(19.dp, VesperSurfaceContainer, NeuDepth.RaisedSmall)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = VesperOnSurface,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun SettingsProtectionOptionRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String,
    supportingText: String? = null,
    isSupportingWarning: Boolean = false,
    supportingTestTag: String? = null,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (selected) {
                    Modifier.neuPressed(16.dp, VesperSurfaceContainerLow)
                } else {
                    Modifier.neuRaised(16.dp, VesperSurfaceContainer, NeuDepth.RaisedSmall)
                },
            )
            .clip(RoundedCornerShape(16.dp)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .testTag(testTag)
                .minimumInteractiveComponentSize()
                .clickable(onClick = onClick)
                .padding(
                    start = 14.dp,
                    end = 14.dp,
                    top = 11.dp,
                    bottom = if (supportingText != null) 6.dp else 11.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(18.dp)
                    .then(
                        if (selected) {
                            Modifier.neuRaised(9.dp, VesperPrimary, NeuDepth.RaisedSmall)
                        } else {
                            Modifier.neuPressed(9.dp, VesperSurfaceContainerLow)
                        },
                    ),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (selected) VesperOnSurface else VesperOnSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
        }
        if (supportingText != null) {
            Text(
                text = supportingText,
                style = MaterialTheme.typography.labelSmall,
                color = if (isSupportingWarning) VesperError else VesperOnSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 14.dp, bottom = 11.dp)
                    .then(
                        if (supportingTestTag != null) {
                            Modifier.testTag(supportingTestTag)
                        } else {
                            Modifier
                        },
                    ),
            )
        }
    }
}

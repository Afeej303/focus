package com.example.ui.screens

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.service.SettingsProtection
import com.example.service.TimeLockMode
import com.example.ui.components.DisableUninstallProtectionDialog
import com.example.ui.components.NeuDepth
import com.example.ui.components.PrayerFocusCallbacks
import com.example.ui.components.PrayerSettingsModal
import com.example.ui.components.SetupPermissionsBanner
import com.example.ui.components.TimeLockCard
import com.example.ui.components.TimeLockEarlyUnlockDialog
import com.example.ui.components.TimeLockExtendDialog
import com.example.ui.components.TimeLockNoticeBanner
import com.example.ui.components.TimeLockSetupDialog
import com.example.ui.components.VesperToggleSwitch
import com.example.ui.components.WebGuardSettingsCard
import com.example.ui.components.neuPressed
import com.example.ui.components.neuRaised
import com.example.ui.state.SetupPermissionPromptState
import com.example.ui.state.VesperUiState
import com.example.ui.theme.VesperOnPrimary
import com.example.ui.theme.VesperOnSurface
import com.example.ui.theme.VesperOnSurfaceVariant
import com.example.ui.theme.VesperPrimary
import com.example.ui.theme.VesperSuccess
import com.example.ui.theme.VesperSurfaceContainer
import com.example.ui.theme.VesperSurfaceContainerLow
import java.util.TimeZone

@Composable
fun SettingsScreen(
    uiState: VesperUiState,
    onToggleBlockNotifications: (Boolean) -> Unit,
    onToggleDimLockScreen: (Boolean) -> Unit,
    onToggleAutoStartSchedules: (Boolean) -> Unit,
    onToggleBlockInstalledWebApps: (Boolean) -> Unit = {},
    onRequestOverlayPermission: () -> Unit,
    onRequestAccessibilityGuard: () -> Unit = {},
    onRequestUsageAccess: () -> Unit = {},
    onRequestAutoTimeSettings: () -> Unit = {},
    onRequestExactAlarmPermission: () -> Unit = {},
    onRequestEnableDeviceAdmin: () -> Unit = {},
    onRequestDisableDeviceAdmin: () -> Unit = {},
    onAttemptDisableDeviceAdminWithPassword: (String) -> Unit = {},
    onClearAdminDisableFeedback: () -> Unit = {},
    onActivatePasswordTimeLock: (Int, String, SettingsProtection) -> Unit = { _, _, _ -> },
    onActivateNoEarlyUnlockTimeLock: (Int, SettingsProtection) -> Unit = { _, _ -> },
    onExtendTimeLock: (Int) -> Unit = {},
    onAttemptEarlyUnlock: (String) -> Unit = {},
    onDismissTimeLockNotice: () -> Unit = {},
    onDismissUninstallProtectionNotice: () -> Unit = {},
    onClearTimeLockUnlockFeedback: () -> Unit = {},
    prayerCallbacks: PrayerFocusCallbacks = PrayerFocusCallbacks(),
    modifier: Modifier = Modifier,
) {
    var showTimeLockSetup by remember { mutableStateOf(false) }
    var showTimeLockExtend by remember { mutableStateOf(false) }
    var showTimeLockUnlock by remember { mutableStateOf(false) }
    var showDisableAdminDialog by remember { mutableStateOf(false) }
    var showPrayerSettingsModal by remember { mutableStateOf(false) }

    val pinnedTzId = uiState.preferences.pinnedTimeZoneId.ifBlank { TimeZone.getDefault().id }

    DisposableEffect(Unit) {
        onDispose {
            onDismissUninstallProtectionNotice()
        }
    }

    LaunchedEffect(uiState.isTimeLockActive) {
        if (uiState.isTimeLockActive && showTimeLockSetup) {
            showTimeLockSetup = false
        }
        if (!uiState.isTimeLockActive && showTimeLockUnlock) {
            showTimeLockUnlock = false
        }
        if (!uiState.isTimeLockActive && showDisableAdminDialog) {
            showDisableAdminDialog = false
        }
    }

    LaunchedEffect(uiState.isDeviceAdminActive) {
        if (!uiState.isDeviceAdminActive && showDisableAdminDialog) {
            showDisableAdminDialog = false
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .testTag("settings_screen"),
        contentAlignment = Alignment.TopCenter,
    ) {
        val maxContentWidth = if (maxWidth >= 720.dp) 680.dp else 480.dp

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = maxContentWidth)
                .testTag("settings_list"),
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item(key = "settings_header") {
                Column {
                    Text(
                        text = stringResource(R.string.settings_title),
                        style = MaterialTheme.typography.headlineMedium,
                        color = VesperOnSurface,
                    )
                    Text(
                        text = stringResource(R.string.settings_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = VesperOnSurfaceVariant,
                    )
                }
            }

            if (uiState.timeLockNotice != null) {
                item(key = "settings_time_lock_notice") {
                    TimeLockNoticeBanner(
                        message = uiState.timeLockNotice,
                        onDismiss = onDismissTimeLockNotice,
                    )
                }
            }

            if (uiState.setupPermissionPrompt != SetupPermissionPromptState.AllEnabled) {
                item(key = "settings_permissions_prompt") {
                    SetupPermissionsBanner(
                        promptState = uiState.setupPermissionPrompt,
                        onEnablePermissions = {
                            val prompt = uiState.setupPermissionPrompt
                            if (prompt is SetupPermissionPromptState.MissingPermissions) {
                                when {
                                    prompt.missingOverlay -> onRequestOverlayPermission()
                                    prompt.missingAccessibility -> onRequestAccessibilityGuard()
                                    prompt.missingUsageAccess -> onRequestUsageAccess()
                                    prompt.missingAutoTime -> onRequestAutoTimeSettings()
                                }
                            }
                        },
                        onEnableUninstallProtection = onRequestEnableDeviceAdmin,
                        onEnableExactAlarm = onRequestExactAlarmPermission,
                    )
                }
            }

            item(key = "setup_checklist_header") {
                Text(
                    text = stringResource(R.string.settings_setup_section),
                    style = MaterialTheme.typography.titleMedium,
                    color = VesperOnSurface,
                )
            }

            item(key = "setup_checklist_cards") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SettingsPermissionRow(
                        title = stringResource(R.string.overlay_permission_title),
                        subtitle = stringResource(
                            if (uiState.hasOverlayPermission) R.string.overlay_permission_granted_desc
                            else R.string.overlay_permission_needed_desc,
                        ),
                        isGranted = uiState.hasOverlayPermission,
                        ctaLabel = stringResource(R.string.overlay_permission_grant_cta),
                        onActionClick = onRequestOverlayPermission,
                        cardTag = "rules_overlay_permission_card",
                        buttonTag = "enable_overlay_permission_button",
                    )
                    SettingsPermissionRow(
                        title = stringResource(R.string.rules_accessibility_guard_title),
                        subtitle = stringResource(
                            if (uiState.hasAccessibilityGuard) R.string.rules_accessibility_guard_granted
                            else R.string.rules_accessibility_guard_needed,
                        ),
                        isGranted = uiState.hasAccessibilityGuard,
                        ctaLabel = stringResource(R.string.rules_guard_enable_cta),
                        onActionClick = onRequestAccessibilityGuard,
                        cardTag = "rules_accessibility_guard_card",
                        buttonTag = "enable_accessibility_guard_button",
                    )
                    SettingsPermissionRow(
                        title = stringResource(R.string.rules_usage_access_title),
                        subtitle = stringResource(
                            if (uiState.hasUsageAccessPermission) R.string.rules_usage_access_granted
                            else R.string.rules_usage_access_needed,
                        ),
                        isGranted = uiState.hasUsageAccessPermission,
                        ctaLabel = stringResource(R.string.rules_guard_enable_cta),
                        onActionClick = onRequestUsageAccess,
                        cardTag = "rules_usage_access_card",
                        buttonTag = "enable_usage_access_button",
                    )
                    SettingsPermissionRow(
                        title = stringResource(R.string.rules_exact_alarm_title),
                        subtitle = stringResource(
                            if (uiState.hasExactAlarmPermission) R.string.rules_exact_alarm_granted
                            else R.string.rules_exact_alarm_needed,
                        ),
                        isGranted = uiState.hasExactAlarmPermission,
                        ctaLabel = stringResource(R.string.rules_guard_enable_cta),
                        onActionClick = onRequestExactAlarmPermission,
                        cardTag = "rules_exact_alarm_card",
                        buttonTag = "enable_exact_alarm_button",
                    )
                    SettingsPermissionRow(
                        title = stringResource(R.string.rules_auto_time_title),
                        subtitle = stringResource(
                            if (uiState.hasAutoTimeEnabled) R.string.settings_auto_time_granted
                            else R.string.rules_auto_time_warning,
                        ),
                        isGranted = uiState.hasAutoTimeEnabled,
                        ctaLabel = stringResource(R.string.rules_guard_enable_cta),
                        onActionClick = onRequestAutoTimeSettings,
                        cardTag = "rules_auto_time_status_card",
                        buttonTag = "enable_auto_time_button",
                    )
                    UninstallProtectionRow(
                        isAdminActive = uiState.isDeviceAdminActive,
                        isTimeLockActive = uiState.isTimeLockActive,
                        onEnableClick = onRequestEnableDeviceAdmin,
                        onDisableClick = {
                            if (uiState.isTimeLockActive && uiState.timeLockState.mode == TimeLockMode.PASSWORD) {
                                onClearAdminDisableFeedback()
                                showDisableAdminDialog = true
                            } else {
                                onRequestDisableDeviceAdmin()
                            }
                        },
                    )
                    if (uiState.uninstallProtectionNotice != null) {
                        TimeLockNoticeBanner(
                            message = uiState.uninstallProtectionNotice,
                            onDismiss = onDismissUninstallProtectionNotice,
                            bannerTestTag = "uninstall_protection_notice_banner",
                        )
                    }
                }
            }

            item(key = "web_guard_section") {
                Spacer(modifier = Modifier.height(4.dp))
                WebGuardSettingsCard(
                    isWebGuardRunning = uiState.isWebGuardRunning,
                    isWebGuardEnabled = uiState.hasWebGuardEnabled,
                    installedBrowsers = uiState.installedBrowsers,
                    browserDetectionStatus = uiState.browserDetectionStatus,
                    nowMillis = uiState.effectiveNowMillis,
                    onOpenAccessibilitySettings = onRequestAccessibilityGuard,
                    blockInstalledWebApps = uiState.preferences.blockInstalledWebApps,
                    isTimeLockActive = uiState.isTimeLockActive,
                    onToggleBlockInstalledWebApps = onToggleBlockInstalledWebApps,
                )
            }

            item(key = "time_lock_section") {
                Spacer(modifier = Modifier.height(4.dp))
                TimeLockCard(
                    timeLockState = uiState.timeLockState,
                    effectiveNowMillis = uiState.effectiveNowMillis,
                    onEnableClick = {
                        if (!uiState.isTimeLockActive) {
                            showTimeLockSetup = true
                        }
                    },
                    onExtendClick = { showTimeLockExtend = true },
                    onUnlockClick = {
                        onClearTimeLockUnlockFeedback()
                        showTimeLockUnlock = true
                    },
                )
            }

            item(key = "prayer_tz_header") {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.settings_prayer_tz_section),
                    style = MaterialTheme.typography.titleMedium,
                    color = VesperOnSurface,
                )
            }

            item(key = "prayer_tz_cards") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_pinned_timezone_card")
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
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.settings_pinned_tz_title),
                                style = MaterialTheme.typography.bodyMedium,
                                color = VesperOnSurface,
                            )
                            Text(
                                text = stringResource(R.string.settings_pinned_tz_desc, pinnedTzId),
                                style = MaterialTheme.typography.labelSmall,
                                color = VesperOnSurfaceVariant,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_prayer_config_card")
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
                                text = stringResource(R.string.settings_prayer_summary_title),
                                style = MaterialTheme.typography.bodyMedium,
                                color = VesperOnSurface,
                            )
                            Text(
                                text = stringResource(
                                    R.string.settings_prayer_summary_desc,
                                    uiState.prayerSettings.locationName,
                                    uiState.prayerSettings.calcMethod.shortLabel,
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = VesperOnSurfaceVariant,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .testTag("settings_configure_prayer_button")
                                .minimumInteractiveComponentSize()
                                .neuRaised(
                                    cornerRadius = 999.dp,
                                    backgroundColor = VesperPrimary,
                                    depth = NeuDepth.RaisedSmall,
                                )
                                .clip(CircleShape)
                                .clickable { showPrayerSettingsModal = true }
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(R.string.settings_configure_cta),
                                style = MaterialTheme.typography.labelSmall,
                                color = VesperOnPrimary,
                            )
                        }
                    }
                }
            }

            item(key = "preferences_header") {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.settings_preferences_section),
                    style = MaterialTheme.typography.titleMedium,
                    color = VesperOnSurface,
                )
            }

            item(key = "preferences_cards") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SettingsToggleCard(
                        title = stringResource(R.string.rules_block_notifications),
                        subtitle = stringResource(R.string.rules_block_notifications_desc),
                        checked = uiState.preferences.blockNotifications,
                        onToggle = { onToggleBlockNotifications(!uiState.preferences.blockNotifications) },
                        testTag = "rule_block_notifications",
                    )
                    SettingsToggleCard(
                        title = stringResource(R.string.rules_dim_lock_screen),
                        subtitle = stringResource(R.string.rules_dim_lock_screen_desc),
                        checked = uiState.preferences.dimLockScreen,
                        onToggle = { onToggleDimLockScreen(!uiState.preferences.dimLockScreen) },
                        testTag = "rule_dim_lock_screen",
                    )
                    SettingsToggleCard(
                        title = stringResource(R.string.rules_auto_start),
                        subtitle = stringResource(R.string.rules_auto_start_desc),
                        checked = uiState.preferences.autoStartSchedules,
                        onToggle = { onToggleAutoStartSchedules(!uiState.preferences.autoStartSchedules) },
                        testTag = "rule_auto_start",
                        showLockIcon = uiState.isTimeLockActive && uiState.preferences.autoStartSchedules,
                    )
                }
            }

            item(key = "settings_bottom_spacer") {
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }

    if (showTimeLockSetup && !uiState.isTimeLockActive) {
        TimeLockSetupDialog(
            onDismiss = { showTimeLockSetup = false },
            onActivatePassword = onActivatePasswordTimeLock,
            onActivateNoEarlyUnlock = onActivateNoEarlyUnlockTimeLock,
            isTimeLockActive = uiState.isTimeLockActive,
            isAutoTimeEnabled = uiState.hasAutoTimeEnabled,
            isAccessibilityServiceRunning = uiState.isAccessibilityServiceRunning,
            isWebGuardServiceRunning = uiState.isWebGuardRunning,
            onOpenAccessibilitySettings = onRequestAccessibilityGuard,
        )
    }

    if (showTimeLockExtend) {
        TimeLockExtendDialog(
            onDismiss = { showTimeLockExtend = false },
            onConfirmExtend = onExtendTimeLock,
        )
    }

    if (showTimeLockUnlock) {
        TimeLockEarlyUnlockDialog(
            timeLockState = uiState.timeLockState,
            effectiveNowMillis = uiState.effectiveNowMillis,
            feedbackMessage = uiState.timeLockUnlockFeedback,
            onDismiss = {
                onClearTimeLockUnlockFeedback()
                showTimeLockUnlock = false
            },
            onSubmitPassword = onAttemptEarlyUnlock,
        )
    }

    if (showDisableAdminDialog && uiState.isDeviceAdminActive) {
        DisableUninstallProtectionDialog(
            timeLockState = uiState.timeLockState,
            effectiveNowMillis = uiState.effectiveNowMillis,
            feedbackMessage = uiState.adminDisableFeedback,
            onDismiss = {
                onClearAdminDisableFeedback()
                showDisableAdminDialog = false
            },
            onSubmitPassword = onAttemptDisableDeviceAdminWithPassword,
        )
    }

    if (showPrayerSettingsModal) {
        PrayerSettingsModal(
            settings = uiState.prayerSettings,
            slots = uiState.prayerSlots,
            locationMessage = uiState.prayerLocationMessage,
            callbacks = prayerCallbacks,
            onDismiss = {
                prayerCallbacks.onClearLocationMessage()
                showPrayerSettingsModal = false
            },
        )
    }
}

@Composable
private fun UninstallProtectionRow(
    isAdminActive: Boolean,
    isTimeLockActive: Boolean,
    onEnableClick: () -> Unit,
    onDisableClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("rules_uninstall_protection_card")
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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = stringResource(R.string.settings_uninstall_protection_title),
                    style = MaterialTheme.typography.bodyMedium,
                    color = VesperOnSurface,
                )
                if (isAdminActive) {
                    Box(
                        modifier = Modifier
                            .neuPressed(
                                cornerRadius = 999.dp,
                                backgroundColor = VesperSurfaceContainerLow,
                            )
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.overlay_permission_granted_badge),
                            style = MaterialTheme.typography.labelSmall,
                            color = VesperSuccess,
                        )
                    }
                }
            }
            Text(
                text = stringResource(
                    if (isAdminActive) R.string.settings_uninstall_protection_active
                    else R.string.settings_uninstall_protection_inactive,
                ),
                style = MaterialTheme.typography.labelSmall,
                color = VesperOnSurfaceVariant,
            )
        }

        if (isAdminActive) {
            Row(
                modifier = Modifier
                    .testTag("disable_uninstall_protection_button")
                    .minimumInteractiveComponentSize()
                    .neuRaised(
                        cornerRadius = 999.dp,
                        backgroundColor = VesperSurfaceContainer,
                        depth = NeuDepth.RaisedSmall,
                    )
                    .clip(CircleShape)
                    .clickable(onClick = onDisableClick)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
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
                    text = stringResource(R.string.settings_uninstall_protection_disable_cta),
                    style = MaterialTheme.typography.labelSmall,
                    color = VesperOnSurfaceVariant,
                )
            }
        } else {
            Box(
                modifier = Modifier
                    .testTag("enable_uninstall_protection_button")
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
private fun SettingsPermissionRow(
    title: String,
    subtitle: String,
    isGranted: Boolean,
    ctaLabel: String,
    onActionClick: () -> Unit,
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
                    .clickable(onClick = onActionClick)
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
}

@Composable
private fun SettingsToggleCard(
    title: String,
    subtitle: String,
    checked: Boolean,
    onToggle: () -> Unit,
    testTag: String,
    showLockIcon: Boolean = false,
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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = VesperOnSurface,
                )
                if (showLockIcon) {
                    Icon(
                        imageVector = Icons.Filled.Lock,
                        contentDescription = stringResource(R.string.time_lock_locked_cd),
                        tint = VesperPrimary,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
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

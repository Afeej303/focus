package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import com.example.data.AllowedAppRuleEntity
import com.example.data.AppRule
import com.example.data.AppRuleMode
import com.example.service.AppRulePolicyEngine
import com.example.service.InstalledLauncherApp
import com.example.service.WebGuardEngine
import com.example.ui.components.AddCustomAllowedAppButton
import com.example.ui.components.BlockedDomainManagementRow
import com.example.ui.components.BlockedWebsiteInputCard
import com.example.ui.components.CustomAllowedAppManagementRow
import com.example.ui.components.CustomAllowedAppPickerDialog
import com.example.ui.components.NeuDepth
import com.example.ui.components.SetupPermissionsBanner
import com.example.ui.components.TimeLockNoticeBanner
import com.example.ui.components.VesperToggleSwitch
import com.example.ui.components.WebGuardDisabledHintRow
import com.example.ui.components.neuPressed
import com.example.ui.components.neuRaised
import com.example.ui.state.SetupPermissionPromptState
import com.example.ui.state.VesperUiState
import com.example.ui.theme.VesperError
import com.example.ui.theme.VesperOnPrimary
import com.example.ui.theme.VesperOnSurface
import com.example.ui.theme.VesperOnSurfaceVariant
import com.example.ui.theme.VesperPrimary
import com.example.ui.theme.VesperSuccess
import com.example.ui.theme.VesperSurface
import com.example.ui.theme.VesperSurfaceContainer
import com.example.ui.theme.VesperSurfaceContainerLow

private enum class AppRulesFilter {
    ALL,
    ACTIVE,
}

@Composable
fun AppRulesScreen(
    uiState: VesperUiState,
    installedApps: List<InstalledLauncherApp>,
    usedTodayMillisByPackage: Map<String, Long>,
    onRefreshInstalledApps: () -> Unit,
    onToggleAppBlocking: (Boolean) -> Unit,
    onRequestRuleChange: (packageName: String, mode: AppRuleMode?, limitMinutes: Int?, blockWebsite: Boolean) -> Unit,
    onToggleBlockWebsite: (packageName: String, blockWebsite: Boolean) -> Unit = { _, _ -> },
    onAddBlockedDomain: (String) -> Unit = {},
    onRemoveBlockedDomain: (String) -> Unit = {},
    onToggleAppPermitted: (AllowedAppRuleEntity) -> Unit = {},
    onCycleAppMode: (AllowedAppRuleEntity) -> Unit = {},
    onAddCustomAllowedApp: (String, String) -> Unit = { _, _ -> },
    onAddCustomAllowedApps: (List<Pair<String, String>>) -> Unit = {},
    onRemoveCustomAllowedApp: (String) -> Unit = {},
    onDismissTimeLockNotice: () -> Unit,
    onRequestUsageAccess: () -> Unit = {},
    onRequestAccessibilityGuard: () -> Unit = {},
    onRequestExactAlarmPermission: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onRequestEnableDeviceAdmin: () -> Unit = {},
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(Unit) {
        onRefreshInstalledApps()
    }

    var searchQuery by remember { mutableStateOf("") }
    var activeFilter by remember { mutableStateOf(AppRulesFilter.ALL) }
    var editingApp by remember { mutableStateOf<InstalledLauncherApp?>(null) }
    var showCustomAppPicker by remember { mutableStateOf(false) }
    var showManageRules by rememberSaveable { mutableStateOf(false) }

    val isManageRulesView = onBack != null || showManageRules

    BackHandler(enabled = onBack == null && showManageRules) {
        showManageRules = false
    }

    val rulesByPackage = remember(uiState.packageRules) {
        uiState.packageRules.associateBy { it.packageName }
    }

    val filteredApps = remember(installedApps, searchQuery, activeFilter, rulesByPackage) {
        val query = searchQuery.trim().lowercase()
        installedApps
            .filter { app ->
                val matchesQuery = query.isEmpty() ||
                    app.appName.lowercase().contains(query) ||
                    app.packageName.lowercase().contains(query)
                if (!matchesQuery) return@filter false
                when (activeFilter) {
                    AppRulesFilter.ALL -> true
                    AppRulesFilter.ACTIVE -> rulesByPackage.containsKey(app.packageName)
                }
            }
            .sortedWith(
                compareByDescending<InstalledLauncherApp> { rulesByPackage.containsKey(it.packageName) }
                    .thenBy { it.appName.lowercase() },
            )
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(VesperSurface)
            .testTag("app_rules_screen"),
        contentAlignment = Alignment.TopCenter,
    ) {
        val maxContentWidth = if (maxWidth >= 720.dp) 680.dp else 480.dp

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = maxContentWidth),
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(key = "app_rules_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    if (isManageRulesView) {
                        Box(
                            modifier = Modifier
                                .testTag("app_rules_back_button")
                                .minimumInteractiveComponentSize()
                                .size(48.dp)
                                .neuRaised(
                                    cornerRadius = 24.dp,
                                    backgroundColor = VesperSurfaceContainer,
                                    depth = NeuDepth.RaisedSmall,
                                )
                                .clip(CircleShape)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = ripple(color = VesperPrimary),
                                    role = Role.Button,
                                    onClick = {
                                        if (onBack != null) {
                                            onBack()
                                        } else {
                                            showManageRules = false
                                        }
                                    },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.app_rules_back_cd),
                                tint = VesperOnSurface,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(
                                if (isManageRulesView) R.string.app_rules_title else R.string.apps_tab_title,
                            ),
                            style = MaterialTheme.typography.headlineMedium,
                            color = VesperOnSurface,
                        )
                        Text(
                            text = stringResource(
                                if (isManageRulesView) R.string.app_rules_subtitle else R.string.apps_tab_subtitle,
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = VesperOnSurfaceVariant,
                        )
                    }
                }
            }

            if (uiState.timeLockNotice != null) {
                item(key = "app_rules_time_lock_notice") {
                    TimeLockNoticeBanner(
                        message = uiState.timeLockNotice,
                        onDismiss = onDismissTimeLockNotice,
                    )
                }
            }

            if (uiState.setupPermissionPrompt != SetupPermissionPromptState.AllEnabled) {
                item(key = "app_rules_permissions_prompt") {
                    SetupPermissionsBanner(
                        promptState = uiState.setupPermissionPrompt,
                        onEnablePermissions = onOpenSettings,
                        onEnableUninstallProtection = onRequestEnableDeviceAdmin,
                        onEnableExactAlarm = onRequestExactAlarmPermission,
                    )
                }
            }

            item(key = "app_blocking_master_switch") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("app_blocking_master_card")
                        .neuRaised(
                            cornerRadius = 20.dp,
                            backgroundColor = VesperSurfaceContainer,
                            depth = NeuDepth.RaisedSmall,
                        )
                        .padding(horizontal = 16.dp, vertical = 13.dp),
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
                                text = stringResource(R.string.app_blocking_switch_title),
                                style = MaterialTheme.typography.bodyMedium,
                                color = VesperOnSurface,
                            )
                            if (uiState.isTimeLockActive && uiState.preferences.appBlockingEnabled) {
                                Icon(
                                    imageVector = Icons.Filled.Lock,
                                    contentDescription = stringResource(R.string.time_lock_locked_cd),
                                    tint = VesperPrimary,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                        Text(
                            text = stringResource(R.string.app_blocking_switch_desc),
                            style = MaterialTheme.typography.labelSmall,
                            color = VesperOnSurfaceVariant,
                        )
                    }
                    VesperToggleSwitch(
                        checked = uiState.preferences.appBlockingEnabled,
                        onCheckedChange = { onToggleAppBlocking(!uiState.preferences.appBlockingEnabled) },
                        modifier = Modifier.testTag("app_blocking_master_toggle"),
                    )
                }
            }

            if (isManageRulesView) {
                item(key = "search_and_filters") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .neuPressed(
                                    cornerRadius = 18.dp,
                                    backgroundColor = VesperSurfaceContainerLow,
                                )
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Search,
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
                                        .testTag("app_rules_search_input"),
                                )
                            }
                            if (searchQuery.isNotEmpty()) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = stringResource(R.string.close_action),
                                    tint = VesperOnSurfaceVariant,
                                    modifier = Modifier
                                        .size(18.dp)
                                        .clickable { searchQuery = "" },
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            FilterChipPill(
                                label = stringResource(R.string.app_rules_filter_all, installedApps.size),
                                selected = activeFilter == AppRulesFilter.ALL,
                                onClick = { activeFilter = AppRulesFilter.ALL },
                                testTag = "app_rules_filter_all",
                            )
                            FilterChipPill(
                                label = stringResource(R.string.app_rules_filter_active, uiState.packageRules.size),
                                selected = activeFilter == AppRulesFilter.ACTIVE,
                                onClick = { activeFilter = AppRulesFilter.ACTIVE },
                                testTag = "app_rules_filter_active",
                            )
                        }
                    }
                }

                if (filteredApps.isEmpty()) {
                    item(key = "empty_apps") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .neuPressed(
                                    cornerRadius = 20.dp,
                                    backgroundColor = VesperSurfaceContainerLow,
                                )
                                .padding(horizontal = 20.dp, vertical = 28.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(R.string.app_rules_empty_state),
                                style = MaterialTheme.typography.bodyMedium,
                                color = VesperOnSurfaceVariant,
                            )
                        }
                    }
                } else {
                    items(
                        items = filteredApps,
                        key = { it.packageName },
                    ) { app ->
                        val rule = rulesByPackage[app.packageName]
                        val usedMillis = usedTodayMillisByPackage[app.packageName] ?: 0L
                        InstalledAppRuleRow(
                            app = app,
                            rule = rule,
                            usedTodayMillis = usedMillis,
                            hasUsageAccess = uiState.hasUsageAccessPermission,
                            hasWebGuardEnabled = uiState.hasWebGuardEnabled || uiState.isWebGuardRunning,
                            isTimeLockActive = uiState.isTimeLockActive,
                            onClick = { editingApp = app },
                            onToggleBlockWebsite = { enabled ->
                                onToggleBlockWebsite(app.packageName, enabled)
                            },
                            onOpenSettings = {
                                showManageRules = false
                                onOpenSettings()
                            },
                        )
                    }
                }
            } else {
                // Compact App Rules entry card in place of the full installed-apps list
                item(key = "manage_app_rules_entry_card") {
                    val ruleCount = uiState.packageRules.size
                    val summaryText = when {
                        ruleCount == 0 -> stringResource(R.string.rules_app_rules_summary_empty)
                        !uiState.preferences.appBlockingEnabled -> stringResource(
                            R.string.rules_app_rules_summary_paused,
                            ruleCount,
                        )
                        else -> stringResource(R.string.rules_app_rules_summary_active, ruleCount)
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("manage_app_rules_card")
                            .neuRaised(
                                cornerRadius = 20.dp,
                                backgroundColor = VesperSurfaceContainer,
                                depth = NeuDepth.RaisedSmall,
                            )
                            .clip(RoundedCornerShape(20.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = ripple(color = VesperPrimary),
                                role = Role.Button,
                                onClick = {
                                    onRefreshInstalledApps()
                                    showManageRules = true
                                },
                            )
                            .padding(horizontal = 16.dp, vertical = 15.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.app_rules_title),
                                style = MaterialTheme.typography.bodyMedium,
                                color = VesperOnSurface,
                            )
                            Text(
                                text = summaryText,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (ruleCount > 0 && uiState.preferences.appBlockingEnabled) {
                                    VesperPrimary
                                } else {
                                    VesperOnSurfaceVariant
                                },
                            )
                        }

                        Box(
                            modifier = Modifier
                                .testTag("manage_app_rules_button")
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
                                    onClick = {
                                        onRefreshInstalledApps()
                                        showManageRules = true
                                    },
                                )
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(R.string.apps_tab_manage_rules_cta),
                                style = MaterialTheme.typography.labelSmall,
                                color = VesperOnPrimary,
                            )
                        }
                    }
                }

                item(key = "blocked_websites_section_header") {
                    Spacer(modifier = Modifier.height(8.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.blocked_websites_section_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = VesperOnSurface,
                            )
                            Text(
                                text = stringResource(
                                    R.string.blocked_websites_count_badge,
                                    uiState.blockedDomains.size,
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (uiState.blockedDomains.isNotEmpty()) VesperPrimary else VesperOnSurfaceVariant,
                            )
                        }

                        if (!uiState.hasWebGuardEnabled && !uiState.isWebGuardRunning) {
                            WebGuardDisabledHintRow(onOpenSettings = onOpenSettings)
                        }

                        BlockedWebsiteInputCard(onAddDomain = onAddBlockedDomain)
                    }
                }

                if (uiState.blockedDomains.isEmpty()) {
                    item(key = "blocked_websites_empty") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("blocked_websites_empty_card")
                                .neuPressed(
                                    cornerRadius = 20.dp,
                                    backgroundColor = VesperSurfaceContainerLow,
                                )
                                .padding(horizontal = 20.dp, vertical = 18.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(R.string.blocked_websites_empty_text),
                                style = MaterialTheme.typography.bodySmall,
                                color = VesperOnSurfaceVariant,
                            )
                        }
                    }
                } else {
                    items(
                        items = uiState.blockedDomains,
                        key = { "blocked_domain_${it.domain}" },
                    ) { domainEntity ->
                        BlockedDomainManagementRow(
                            entity = domainEntity,
                            isTimeLockActive = uiState.isTimeLockActive,
                            onRemove = { onRemoveBlockedDomain(domainEntity.domain) },
                        )
                    }
                }

                item(key = "focus_allowlist_section_header") {
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                            Text(
                                text = stringResource(R.string.apps_tab_focus_allowlist_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = VesperOnSurface,
                            )
                            Text(
                                text = stringResource(
                                    R.string.rules_permitted_badge,
                                    uiState.customAllowedApps.size,
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = VesperPrimary,
                            )
                        }
                        AddCustomAllowedAppButton(
                            isTimeLockActive = uiState.isTimeLockActive,
                            onClick = {
                                onRefreshInstalledApps()
                                showCustomAppPicker = true
                            },
                        )
                    }
                }

                if (uiState.customAllowedApps.isEmpty()) {
                    item(key = "focus_allowlist_empty") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("focus_allowlist_empty_card")
                                .neuPressed(
                                    cornerRadius = 20.dp,
                                    backgroundColor = VesperSurfaceContainerLow,
                                )
                                .padding(horizontal = 20.dp, vertical = 22.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(R.string.focus_allowlist_empty_text),
                                style = MaterialTheme.typography.bodyMedium,
                                color = VesperOnSurfaceVariant,
                            )
                        }
                    }
                } else {
                    items(
                        items = uiState.customAllowedApps,
                        key = { "allowlist_custom_${it.packageName}" },
                    ) { customApp ->
                        val hasBlockedConflict = uiState.preferences.appBlockingEnabled &&
                            rulesByPackage[customApp.packageName]?.mode == AppRuleMode.BLOCKED
                        CustomAllowedAppManagementRow(
                            app = customApp,
                            isOverriddenByBlockedRule = hasBlockedConflict,
                            onRemove = { onRemoveCustomAllowedApp(customApp.packageName) },
                        )
                    }
                }
            }

            item(key = "bottom_spacer") {
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }

    val targetApp = editingApp
    if (targetApp != null) {
        AppRuleEditorDialog(
            app = targetApp,
            existingRule = rulesByPackage[targetApp.packageName],
            hasWebGuardEnabled = uiState.hasWebGuardEnabled || uiState.isWebGuardRunning,
            isTimeLockActive = uiState.isTimeLockActive,
            onOpenSettings = {
                editingApp = null
                showManageRules = false
                onOpenSettings()
            },
            onDismiss = { editingApp = null },
            onConfirm = { mode, limitMinutes, blockWebsite ->
                onRequestRuleChange(targetApp.packageName, mode, limitMinutes, blockWebsite)
                editingApp = null
            },
        )
    }

    if (showCustomAppPicker) {
        CustomAllowedAppPickerDialog(
            installedApps = installedApps,
            existingCustomPackages = uiState.customAllowedApps.map { it.packageName }.toSet(),
            packageRulesByPackage = rulesByPackage,
            appBlockingEnabled = uiState.preferences.appBlockingEnabled,
            isTimeLockActive = uiState.isTimeLockActive,
            onConfirmAddMultiple = { apps ->
                if (apps.size == 1) {
                    val only = apps.first()
                    onAddCustomAllowedApp(only.packageName, only.appName)
                } else if (apps.isNotEmpty()) {
                    onAddCustomAllowedApps(apps.map { it.packageName to it.appName })
                }
            },
            onDismiss = { showCustomAppPicker = false },
        )
    }
}

@Composable
private fun FilterChipPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String,
) {
    Box(
        modifier = Modifier
            .testTag(testTag)
            .minimumInteractiveComponentSize()
            .then(
                if (selected) {
                    Modifier.neuPressed(
                        cornerRadius = 999.dp,
                        backgroundColor = VesperSurfaceContainerLow,
                    )
                } else {
                    Modifier.neuRaised(
                        cornerRadius = 999.dp,
                        backgroundColor = VesperSurfaceContainer,
                        depth = NeuDepth.RaisedSmall,
                    )
                }
            )
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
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
private fun InstalledAppRuleRow(
    app: InstalledLauncherApp,
    rule: AppRule?,
    usedTodayMillis: Long,
    hasUsageAccess: Boolean,
    hasWebGuardEnabled: Boolean,
    isTimeLockActive: Boolean,
    onClick: () -> Unit,
    onToggleBlockWebsite: (Boolean) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val usedMinutes = (usedTodayMillis / 60_000L).toInt().coerceAtLeast(0)
    val limitReached = rule?.mode == AppRuleMode.DAILY_LIMIT &&
        AppRulePolicyEngine.isDailyLimitReached(usedTodayMillis, rule.limitMinutes)
    val badgeColor = when (rule?.mode) {
        AppRuleMode.BLOCKED -> VesperError
        AppRuleMode.DAILY_LIMIT -> if (limitReached) VesperError else VesperPrimary
        null -> VesperOnSurfaceVariant
    }

    val statusLabel = when (rule?.mode) {
        AppRuleMode.BLOCKED -> stringResource(R.string.app_rules_mode_blocked)
        AppRuleMode.DAILY_LIMIT -> {
            if (hasUsageAccess) {
                stringResource(R.string.app_rules_daily_limit_used_badge, rule.limitMinutes, usedMinutes)
            } else {
                stringResource(R.string.app_rules_daily_limit_badge, rule.limitMinutes)
            }
        }
        null -> stringResource(R.string.app_rules_mode_none)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("installed_app_row_${app.packageName}")
            .neuRaised(
                cornerRadius = 20.dp,
                backgroundColor = VesperSurfaceContainer,
                depth = NeuDepth.RaisedSmall,
            )
            .clip(RoundedCornerShape(20.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(color = VesperPrimary),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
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
                        .size(42.dp)
                        .neuPressed(
                            cornerRadius = 10.dp,
                            backgroundColor = VesperSurfaceContainerLow,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (app.iconBitmap != null) {
                        Image(
                            bitmap = app.iconBitmap,
                            contentDescription = app.appName,
                            modifier = Modifier
                                .size(28.dp)
                                .clip(RoundedCornerShape(6.dp)),
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Filled.Apps,
                            contentDescription = app.appName,
                            tint = VesperOnSurfaceVariant,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = app.appName,
                            style = MaterialTheme.typography.bodyMedium,
                            color = VesperOnSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (isTimeLockActive && rule != null) {
                            Icon(
                                imageVector = Icons.Filled.Lock,
                                contentDescription = stringResource(R.string.time_lock_locked_cd),
                                tint = VesperPrimary,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                    }
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = badgeColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Box(
                modifier = Modifier
                    .neuPressed(
                        cornerRadius = 999.dp,
                        backgroundColor = VesperSurfaceContainerLow,
                    )
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(
                    text = stringResource(
                        if (rule != null) R.string.app_rules_edit_cta else R.string.app_rules_set_cta,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (rule != null) VesperPrimary else VesperOnSurfaceVariant,
                )
            }
        }

        if (rule?.mode == AppRuleMode.DAILY_LIMIT && hasUsageAccess) {
            val limitMillis = AppRulePolicyEngine.dailyLimitMillis(rule.limitMinutes)
            val fraction = if (limitMillis <= 0L) 1f else (usedTodayMillis.toFloat() / limitMillis.toFloat()).coerceIn(0f, 1f)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .neuPressed(
                        cornerRadius = 999.dp,
                        backgroundColor = VesperSurfaceContainerLow,
                    ),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction)
                        .height(6.dp)
                        .clip(CircleShape)
                        .background(if (limitReached) VesperError else VesperPrimary),
                )
            }
        }

        if (rule != null) {
            val builtInDomains = remember(app.packageName) {
                WebGuardEngine.builtInDomainsForPackage(app.packageName)
            }
            val websiteSubtitle = if (builtInDomains.isNotEmpty()) {
                stringResource(R.string.app_rule_block_website_domains_desc, builtInDomains.joinToString(", "))
            } else {
                stringResource(R.string.app_rule_block_website_generic_desc)
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .neuPressed(
                        cornerRadius = 14.dp,
                        backgroundColor = VesperSurfaceContainerLow,
                    )
                    .padding(horizontal = 12.dp, vertical = 8.dp),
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
                            text = stringResource(R.string.app_rule_block_website_title),
                            style = MaterialTheme.typography.labelMedium,
                            color = VesperOnSurface,
                        )
                        if (isTimeLockActive && rule.blockWebsite) {
                            Icon(
                                imageVector = Icons.Filled.Lock,
                                contentDescription = stringResource(R.string.time_lock_locked_cd),
                                tint = VesperPrimary,
                                modifier = Modifier.size(12.dp),
                            )
                        }
                    }
                    Text(
                        text = websiteSubtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = VesperOnSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                VesperToggleSwitch(
                    checked = rule.blockWebsite,
                    onCheckedChange = { onToggleBlockWebsite(!rule.blockWebsite) },
                    modifier = Modifier.testTag("block_website_toggle_${app.packageName}"),
                )
            }

            if (rule.blockWebsite && !hasWebGuardEnabled) {
                WebGuardDisabledHintRow(onOpenSettings = onOpenSettings)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppRuleEditorDialog(
    app: InstalledLauncherApp,
    existingRule: AppRule?,
    hasWebGuardEnabled: Boolean,
    isTimeLockActive: Boolean,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
    onConfirm: (mode: AppRuleMode?, limitMinutes: Int?, blockWebsite: Boolean) -> Unit,
) {
    var selectedMode by remember(app.packageName) { mutableStateOf(existingRule?.mode) }
    var limitMinutes by remember(app.packageName) {
        mutableIntStateOf(
            existingRule?.takeIf { it.mode == AppRuleMode.DAILY_LIMIT }?.limitMinutes ?: 30,
        )
    }
    var blockWebsite by remember(app.packageName) {
        mutableStateOf(existingRule?.blockWebsite ?: true)
    }

    val proposedRule = selectedMode?.let { mode ->
        AppRule(
            packageName = app.packageName,
            mode = mode,
            limitMinutes = if (mode == AppRuleMode.BLOCKED) 0 else limitMinutes,
            blockWebsite = blockWebsite,
        )
    }
    val isLoosening = AppRulePolicyEngine.isLooseningChange(existingRule, proposedRule)
    val isBlockedByTimeLock = isTimeLockActive && isLoosening
    val isUnchanged = existingRule == proposedRule
    val canSave = !isUnchanged && !isBlockedByTimeLock

    val limitPresets = listOf(5, 15, 30, 45, 60, 90, 120)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .widthIn(max = 460.dp)
                .neuRaised(
                    cornerRadius = 28.dp,
                    backgroundColor = VesperSurfaceContainer,
                    depth = NeuDepth.Raised,
                )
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
                        text = app.appName,
                        style = MaterialTheme.typography.titleLarge,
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

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ModeChoiceButton(
                    label = stringResource(R.string.app_rules_mode_none),
                    selected = selectedMode == null,
                    onClick = { selectedMode = null },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("mode_choice_none"),
                )
                ModeChoiceButton(
                    label = stringResource(R.string.app_rules_mode_blocked),
                    selected = selectedMode == AppRuleMode.BLOCKED,
                    onClick = { selectedMode = AppRuleMode.BLOCKED },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("mode_choice_blocked"),
                )
                ModeChoiceButton(
                    label = stringResource(R.string.app_rules_mode_daily_limit),
                    selected = selectedMode == AppRuleMode.DAILY_LIMIT,
                    onClick = { selectedMode = AppRuleMode.DAILY_LIMIT },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("mode_choice_daily_limit"),
                )
            }

            if (selectedMode == AppRuleMode.DAILY_LIMIT) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.app_rules_daily_limit_label),
                            style = MaterialTheme.typography.labelMedium,
                            color = VesperOnSurfaceVariant,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            StepperIconButton(
                                icon = Icons.Filled.Remove,
                                contentDescription = stringResource(R.string.app_rules_decrease_limit_cd),
                                onClick = {
                                    limitMinutes = (limitMinutes - 5).coerceAtLeast(
                                        AppRulePolicyEngine.MIN_LIMIT_MINUTES,
                                    )
                                },
                                testTag = "daily_limit_decrease",
                            )
                            Text(
                                text = "${limitMinutes}m",
                                style = MaterialTheme.typography.titleMedium,
                                color = VesperPrimary,
                            )
                            StepperIconButton(
                                icon = Icons.Filled.Add,
                                contentDescription = stringResource(R.string.app_rules_increase_limit_cd),
                                onClick = {
                                    limitMinutes = (limitMinutes + 5).coerceAtMost(
                                        AppRulePolicyEngine.MAX_LIMIT_MINUTES,
                                    )
                                },
                                testTag = "daily_limit_increase",
                            )
                        }
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        limitPresets.forEach { preset ->
                            val isSelected = limitMinutes == preset
                            Box(
                                modifier = Modifier
                                    .then(
                                        if (isSelected) {
                                            Modifier.neuPressed(
                                                cornerRadius = 999.dp,
                                                backgroundColor = VesperSurfaceContainerLow,
                                            )
                                        } else {
                                            Modifier.neuRaised(
                                                cornerRadius = 999.dp,
                                                backgroundColor = VesperSurfaceContainer,
                                                depth = NeuDepth.RaisedSmall,
                                            )
                                        }
                                    )
                                    .clip(CircleShape)
                                    .clickable { limitMinutes = preset }
                                    .padding(horizontal = 12.dp, vertical = 7.dp),
                            ) {
                                Text(
                                    text = "${preset}m",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isSelected) VesperPrimary else VesperOnSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }

            if (selectedMode != null) {
                val builtInDomains = remember(app.packageName) {
                    WebGuardEngine.builtInDomainsForPackage(app.packageName)
                }
                val websiteSubtitle = if (builtInDomains.isNotEmpty()) {
                    stringResource(R.string.app_rule_block_website_domains_desc, builtInDomains.joinToString(", "))
                } else {
                    stringResource(R.string.app_rule_block_website_generic_desc)
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .neuPressed(
                                cornerRadius = 16.dp,
                                backgroundColor = VesperSurfaceContainerLow,
                            )
                            .padding(horizontal = 14.dp, vertical = 10.dp),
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
                                    text = stringResource(R.string.app_rule_block_website_title),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = VesperOnSurface,
                                )
                                if (isTimeLockActive && existingRule?.blockWebsite == true) {
                                    Icon(
                                        imageVector = Icons.Filled.Lock,
                                        contentDescription = stringResource(R.string.time_lock_locked_cd),
                                        tint = VesperPrimary,
                                        modifier = Modifier.size(13.dp),
                                    )
                                }
                            }
                            Text(
                                text = websiteSubtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = VesperOnSurfaceVariant,
                            )
                        }
                        VesperToggleSwitch(
                            checked = blockWebsite,
                            onCheckedChange = { blockWebsite = !blockWebsite },
                            modifier = Modifier.testTag("editor_block_website_toggle"),
                        )
                    }

                    if (blockWebsite && !hasWebGuardEnabled) {
                        WebGuardDisabledHintRow(onOpenSettings = onOpenSettings)
                    }
                }
            }

            if (isTimeLockActive) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .neuPressed(
                            cornerRadius = 16.dp,
                            backgroundColor = VesperSurfaceContainerLow,
                        )
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = stringResource(
                            if (isBlockedByTimeLock) R.string.app_rules_time_lock_loosening_blocked
                            else R.string.app_rules_tightening_immediate_notice,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isBlockedByTimeLock) VesperError else VesperSuccess,
                    )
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
                        .neuRaised(
                            cornerRadius = 18.dp,
                            backgroundColor = VesperSurfaceContainer,
                            depth = NeuDepth.RaisedSmall,
                        )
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
                        .testTag("app_rule_save_button")
                        .minimumInteractiveComponentSize()
                        .neuRaised(
                            cornerRadius = 18.dp,
                            backgroundColor = if (canSave) VesperPrimary else VesperSurfaceContainer,
                            depth = NeuDepth.RaisedSmall,
                        )
                        .clip(RoundedCornerShape(18.dp))
                        .clickable(enabled = canSave) {
                            onConfirm(
                                selectedMode,
                                if (selectedMode == AppRuleMode.DAILY_LIMIT) limitMinutes else null,
                                blockWebsite,
                            )
                        }
                        .padding(vertical = 13.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(
                            if (isBlockedByTimeLock) R.string.time_lock_locked_cta
                            else R.string.app_rules_apply_now_cta,
                        ),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (canSave) VesperOnPrimary else VesperOnSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun ModeChoiceButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .then(
                if (selected) {
                    Modifier.neuPressed(
                        cornerRadius = 14.dp,
                        backgroundColor = VesperSurfaceContainerLow,
                    )
                } else {
                    Modifier.neuRaised(
                        cornerRadius = 14.dp,
                        backgroundColor = VesperSurfaceContainer,
                        depth = NeuDepth.RaisedSmall,
                    )
                }
            )
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) VesperPrimary else VesperOnSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun StepperIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    testTag: String,
) {
    Box(
        modifier = Modifier
            .testTag(testTag)
            .size(38.dp)
            .neuRaised(
                cornerRadius = 19.dp,
                backgroundColor = VesperSurfaceContainer,
                depth = NeuDepth.RaisedSmall,
            )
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

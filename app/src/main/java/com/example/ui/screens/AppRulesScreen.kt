package com.example.ui.screens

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
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Schedule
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
import com.example.data.PendingAppRuleChange
import com.example.service.AppRulePolicyEngine
import com.example.service.InstalledLauncherApp
import com.example.ui.components.NeuDepth
import com.example.ui.components.neuPressed
import com.example.ui.components.neuRaised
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
    PENDING,
}

@Composable
fun AppRulesScreen(
    uiState: VesperUiState,
    installedApps: List<InstalledLauncherApp>,
    usedTodayMillisByPackage: Map<String, Long>,
    effectiveNowMillis: Long,
    onRefreshInstalledApps: () -> Unit,
    onRequestRuleChange: (packageName: String, mode: AppRuleMode?, limitMinutes: Int?) -> Unit,
    onCancelPendingChange: (packageName: String) -> Unit,
    onRequestUsageAccess: () -> Unit,
    onRequestAccessibilityGuard: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(Unit) {
        onRefreshInstalledApps()
    }

    var searchQuery by remember { mutableStateOf("") }
    var activeFilter by remember { mutableStateOf(AppRulesFilter.ALL) }
    var editingApp by remember { mutableStateOf<InstalledLauncherApp?>(null) }

    val rulesByPackage = remember(uiState.packageRules) {
        uiState.packageRules.associateBy { it.packageName }
    }
    val pendingByPackage = remember(uiState.pendingAppRuleChanges) {
        uiState.pendingAppRuleChanges.associateBy { it.packageName }
    }
    val appNamesByPackage = remember(installedApps) {
        installedApps.associate { it.packageName to it.appName }
    }

    val filteredApps = remember(installedApps, searchQuery, activeFilter, rulesByPackage, pendingByPackage) {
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
                    AppRulesFilter.PENDING -> pendingByPackage.containsKey(app.packageName)
                }
            }
            .sortedWith(
                compareByDescending<InstalledLauncherApp> { rulesByPackage.containsKey(it.packageName) }
                    .thenByDescending { pendingByPackage.containsKey(it.packageName) }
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
                                onClick = onBack,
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

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.app_rules_title),
                            style = MaterialTheme.typography.headlineMedium,
                            color = VesperOnSurface,
                        )
                        Text(
                            text = stringResource(R.string.app_rules_subtitle),
                            style = MaterialTheme.typography.bodyMedium,
                            color = VesperOnSurfaceVariant,
                        )
                    }
                }
            }

            if (!uiState.hasUsageAccessPermission || !uiState.hasAccessibilityGuard) {
                item(key = "app_rules_permission_banners") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (!uiState.hasUsageAccessPermission) {
                            CompactPermissionBanner(
                                title = stringResource(R.string.rules_usage_access_title),
                                subtitle = stringResource(R.string.app_rules_usage_access_note),
                                ctaLabel = stringResource(R.string.rules_guard_enable_cta),
                                onClick = onRequestUsageAccess,
                                testTag = "app_rules_usage_access_cta",
                            )
                        }
                        if (!uiState.hasAccessibilityGuard) {
                            CompactPermissionBanner(
                                title = stringResource(R.string.rules_accessibility_guard_title),
                                subtitle = stringResource(R.string.app_rules_accessibility_note),
                                ctaLabel = stringResource(R.string.rules_guard_enable_cta),
                                onClick = onRequestAccessibilityGuard,
                                testTag = "app_rules_accessibility_cta",
                            )
                        }
                    }
                }
            }

            if (uiState.pendingAppRuleChanges.isNotEmpty()) {
                item(key = "pending_changes_header") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.app_rules_pending_section),
                            style = MaterialTheme.typography.titleMedium,
                            color = VesperOnSurface,
                        )
                        Text(
                            text = stringResource(
                                R.string.app_rules_pending_count,
                                uiState.pendingAppRuleChanges.size,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = VesperPrimary,
                        )
                    }
                }

                items(
                    items = uiState.pendingAppRuleChanges,
                    key = { "pending_${it.packageName}" },
                ) { pending ->
                    PendingRuleChangeCard(
                        pending = pending,
                        appName = appNamesByPackage[pending.packageName] ?: pending.packageName,
                        effectiveNowMillis = effectiveNowMillis,
                        onCancel = { onCancelPendingChange(pending.packageName) },
                    )
                }
            }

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
                        if (uiState.pendingAppRuleChanges.isNotEmpty()) {
                            FilterChipPill(
                                label = stringResource(
                                    R.string.app_rules_filter_pending,
                                    uiState.pendingAppRuleChanges.size,
                                ),
                                selected = activeFilter == AppRulesFilter.PENDING,
                                onClick = { activeFilter = AppRulesFilter.PENDING },
                                testTag = "app_rules_filter_pending",
                            )
                        }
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
                    val pending = pendingByPackage[app.packageName]
                    val usedMillis = usedTodayMillisByPackage[app.packageName] ?: 0L
                    InstalledAppRuleRow(
                        app = app,
                        rule = rule,
                        pending = pending,
                        usedTodayMillis = usedMillis,
                        hasUsageAccess = uiState.hasUsageAccessPermission,
                        effectiveNowMillis = effectiveNowMillis,
                        onClick = { editingApp = app },
                    )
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
            existingPending = pendingByPackage[targetApp.packageName],
            effectiveNowMillis = effectiveNowMillis,
            onDismiss = { editingApp = null },
            onConfirm = { mode, limitMinutes ->
                onRequestRuleChange(targetApp.packageName, mode, limitMinutes)
                editingApp = null
            },
        )
    }
}

@Composable
private fun CompactPermissionBanner(
    title: String,
    subtitle: String,
    ctaLabel: String,
    onClick: () -> Unit,
    testTag: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .neuRaised(
                cornerRadius = 18.dp,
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
        Box(
            modifier = Modifier
                .testTag(testTag)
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
                text = ctaLabel,
                style = MaterialTheme.typography.labelSmall,
                color = VesperOnPrimary,
            )
        }
    }
}

@Composable
private fun PendingRuleChangeCard(
    pending: PendingAppRuleChange,
    appName: String,
    effectiveNowMillis: Long,
    onCancel: () -> Unit,
) {
    val changeSummary = when {
        pending.isRemoval || pending.targetMode == null ->
            stringResource(R.string.app_rules_pending_removing)
        pending.targetMode == AppRuleMode.DAILY_LIMIT ->
            stringResource(R.string.app_rules_pending_daily_limit, pending.targetLimitMinutes ?: 30)
        else ->
            stringResource(R.string.app_rules_mode_blocked)
    }
    val remainingLabel = formatPendingRemaining(pending.effectiveAtMillis, effectiveNowMillis)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("pending_rule_card_${pending.packageName}")
            .neuPressed(
                cornerRadius = 20.dp,
                backgroundColor = VesperSurfaceContainerLow,
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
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
            Icon(
                imageVector = Icons.Filled.Schedule,
                contentDescription = null,
                tint = VesperPrimary,
                modifier = Modifier.size(20.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = appName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = VesperOnSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = changeSummary,
                    style = MaterialTheme.typography.labelSmall,
                    color = VesperPrimary,
                )
                Text(
                    text = stringResource(R.string.app_rules_pending_effective_in, remainingLabel),
                    style = MaterialTheme.typography.labelSmall,
                    color = VesperOnSurfaceVariant,
                )
            }
        }

        Box(
            modifier = Modifier
                .testTag("cancel_pending_${pending.packageName}")
                .minimumInteractiveComponentSize()
                .neuRaised(
                    cornerRadius = 999.dp,
                    backgroundColor = VesperSurfaceContainer,
                    depth = NeuDepth.RaisedSmall,
                )
                .clip(CircleShape)
                .clickable(onClick = onCancel)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.app_rules_cancel_pending),
                style = MaterialTheme.typography.labelSmall,
                color = VesperOnSurface,
            )
        }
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
    pending: PendingAppRuleChange?,
    usedTodayMillis: Long,
    hasUsageAccess: Boolean,
    effectiveNowMillis: Long,
    onClick: () -> Unit,
) {
    val usedMinutes = (usedTodayMillis / 60_000L).toInt().coerceAtLeast(0)
    val badgeColor = when (rule?.mode) {
        AppRuleMode.BLOCKED -> VesperError
        AppRuleMode.DAILY_LIMIT -> {
            if (AppRulePolicyEngine.isDailyLimitReached(usedTodayMillis, rule.limitMinutes)) {
                VesperError
            } else {
                VesperPrimary
            }
        }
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

    Row(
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
                Text(
                    text = app.appName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = VesperOnSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = badgeColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (pending != null) {
                    val rem = formatPendingRemaining(pending.effectiveAtMillis, effectiveNowMillis)
                    Text(
                        text = stringResource(R.string.app_rules_row_pending_pill, rem),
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
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppRuleEditorDialog(
    app: InstalledLauncherApp,
    existingRule: AppRule?,
    existingPending: PendingAppRuleChange?,
    effectiveNowMillis: Long,
    onDismiss: () -> Unit,
    onConfirm: (mode: AppRuleMode?, limitMinutes: Int?) -> Unit,
) {
    var selectedMode by remember(app.packageName) { mutableStateOf(existingRule?.mode) }
    var limitMinutes by remember(app.packageName) {
        mutableIntStateOf(
            existingRule?.takeIf { it.mode == AppRuleMode.DAILY_LIMIT }?.limitMinutes ?: 30,
        )
    }

    val proposedRule = selectedMode?.let { mode ->
        AppRule(
            packageName = app.packageName,
            mode = mode,
            limitMinutes = if (mode == AppRuleMode.BLOCKED) 0 else limitMinutes,
        )
    }
    val isLoosening = AppRulePolicyEngine.isLooseningChange(existingRule, proposedRule)
    val isUnchanged = existingRule == proposedRule && existingPending == null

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

            // Mode selector: No rule | Blocked | Daily limit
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

            // Policy banner explaining immediate tightening vs 24h loosening delay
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
                    text = when {
                        isLoosening -> stringResource(R.string.app_rules_loosening_delay_notice)
                        existingPending != null && !isLoosening -> {
                            val rem = formatPendingRemaining(existingPending.effectiveAtMillis, effectiveNowMillis)
                            stringResource(R.string.app_rules_tightening_cancels_pending, rem)
                        }
                        else -> stringResource(R.string.app_rules_tightening_immediate_notice)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isLoosening) VesperPrimary else VesperSuccess,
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
                            backgroundColor = if (isUnchanged) VesperSurfaceContainer else VesperPrimary,
                            depth = NeuDepth.RaisedSmall,
                        )
                        .clip(RoundedCornerShape(18.dp))
                        .clickable(enabled = !isUnchanged) {
                            onConfirm(
                                selectedMode,
                                if (selectedMode == AppRuleMode.DAILY_LIMIT) limitMinutes else null,
                            )
                        }
                        .padding(vertical = 13.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(
                            if (isLoosening) R.string.app_rules_schedule_24h_cta
                            else R.string.app_rules_apply_now_cta,
                        ),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (isUnchanged) VesperOnSurfaceVariant else VesperOnPrimary,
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

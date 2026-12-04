package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Tune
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.AllowedAppRuleEntity
import com.example.data.AppRuleMode
import com.example.data.CustomAllowedAppEntity
import com.example.service.FocusSessionController
import com.example.ui.components.NeuDepth
import com.example.ui.components.iconForAppKey
import com.example.ui.components.neuPressed
import com.example.ui.components.neuRaised
import com.example.ui.state.ActiveTimerState
import com.example.ui.state.AmbientTrack
import com.example.ui.state.VesperUiState
import com.example.ui.theme.VesperError
import com.example.ui.theme.VesperOnPrimary
import com.example.ui.theme.VesperOnSurface
import com.example.ui.theme.VesperOnSurfaceVariant
import com.example.ui.theme.VesperPrimary
import com.example.ui.theme.VesperPrimaryContainer
import com.example.ui.theme.VesperSuccess
import com.example.ui.theme.VesperSurfaceContainer
import com.example.ui.theme.VesperSurfaceContainerHigh
import com.example.ui.theme.VesperSurfaceContainerLow
import com.example.ui.theme.VesperSurfaceContainerLowest
import com.example.ui.theme.VesperSurfaceDim

private sealed interface OverlayDialog {
    data object NotesDrawer : OverlayDialog
    data object AmbientAudioDrawer : OverlayDialog
    data class AppFallback(val appName: String, val detail: String) : OverlayDialog
}

@Composable
fun FocusSessionOverlayScreen(
    uiState: VesperUiState,
    hasOverlayPermission: Boolean = uiState.hasOverlayPermission,
    isSystemOverlayWindow: Boolean = false,
    isScreenInteractive: Boolean = true,
    onStartFocus: () -> Unit,
    onSelectDurationMinutes: (Int) -> Unit = {},
    onSaveNotes: (String) -> Unit,
    onSelectAmbientTrack: (AmbientTrack) -> Unit,
    onOpenRules: () -> Unit,
    onOpenApps: () -> Unit = onOpenRules,
    onRequestOverlayPermission: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var activeDialog by remember { mutableStateOf<OverlayDialog?>(null) }
    val isLocked = uiState.timer.isActive

    // When a focus session is active, block back navigation so user cannot exit overlay
    SafeBackHandler(enabled = isLocked && activeDialog == null) {
        // Intentionally consumed to enforce strict focus lockdown
    }

    val blockedPackages = remember(uiState.packageRules, uiState.preferences.appBlockingEnabled) {
        if (!uiState.preferences.appBlockingEnabled) {
            emptySet()
        } else {
            uiState.packageRules
                .filter { it.mode == AppRuleMode.BLOCKED }
                .map { it.packageName }
                .toSet()
        }
    }

    val handleOpenApp: (AllowedAppRuleEntity) -> Unit = { rule ->
        when (rule.iconKey) {
            "notes" -> activeDialog = OverlayDialog.NotesDrawer
            "audio" -> activeDialog = OverlayDialog.AmbientAudioDrawer
            else -> {
                val launched = FocusSessionController.openPermittedExternalApp(context, rule)
                if (!launched) {
                    activeDialog = OverlayDialog.AppFallback(rule.appName, rule.permissionMode)
                }
            }
        }
    }

    val handleOpenCustomApp: (CustomAllowedAppEntity) -> Unit = { app ->
        if (app.packageName in blockedPackages) {
            activeDialog = OverlayDialog.AppFallback(
                appName = app.appName,
                detail = context.getString(R.string.custom_allowlist_blocked_conflict_short),
            )
        } else {
            val launched = FocusSessionController.openCustomAllowedApp(
                context = context,
                packageName = app.packageName,
                appName = app.appName,
            )
            if (!launched) {
                activeDialog = OverlayDialog.AppFallback(
                    appName = app.appName,
                    detail = context.getString(R.string.custom_allowlist_custom_badge),
                )
            }
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter,
        ) {
            val isWide = maxWidth >= 720.dp

            if (isWide) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 960.dp)
                        .padding(horizontal = 32.dp, vertical = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(32.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(20.dp),
                    ) {
                        DialSection(
                            timer = uiState.timer,
                            selectedDurationMinutes = uiState.preferences.customDurationMinutes,
                            nextWindowLabel = if (!isSystemOverlayWindow) uiState.nextWindowLabel else null,
                            showQuickDurations = !isLocked && !isSystemOverlayWindow,
                            isScreenInteractive = isScreenInteractive,
                            onSelectDurationMinutes = onSelectDurationMinutes,
                            onStartFocus = onStartFocus,
                        )
                    }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (!hasOverlayPermission && !isSystemOverlayWindow) {
                            OverlayPermissionBanner(onGrantClick = onRequestOverlayPermission)
                        } else if (!isLocked && !isSystemOverlayWindow && !uiState.hasAutoTimeEnabled) {
                            AntiBypassHintBanner(
                                title = stringResource(R.string.overlay_auto_time_warning_title),
                                description = stringResource(R.string.overlay_auto_time_warning_desc),
                                onSetupClick = onOpenRules,
                            )
                        } else if (!isLocked && !isSystemOverlayWindow &&
                            !uiState.hasAccessibilityGuard && !uiState.hasUsageAccessPermission
                        ) {
                            AntiBypassHintBanner(onSetupClick = onOpenRules)
                        }
                        AllowedAppsSection(
                            permittedApps = uiState.permittedAppRules,
                            customAllowedApps = uiState.customAllowedApps,
                            blockedPackages = blockedPackages,
                            isLocked = isLocked,
                            activeAmbientTrack = uiState.activeAmbientTrack,
                            onOpenApp = handleOpenApp,
                            onOpenCustomApp = handleOpenCustomApp,
                            onOpenRules = onOpenApps,
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 480.dp),
                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (!hasOverlayPermission && !isSystemOverlayWindow) {
                        item(key = "overlay_permission_banner") {
                            OverlayPermissionBanner(onGrantClick = onRequestOverlayPermission)
                        }
                    } else if (!isLocked && !isSystemOverlayWindow && !uiState.hasAutoTimeEnabled) {
                        item(key = "auto_time_warning_banner") {
                            AntiBypassHintBanner(
                                title = stringResource(R.string.overlay_auto_time_warning_title),
                                description = stringResource(R.string.overlay_auto_time_warning_desc),
                                onSetupClick = onOpenRules,
                            )
                        }
                    } else if (!isLocked && !isSystemOverlayWindow &&
                        !uiState.hasAccessibilityGuard && !uiState.hasUsageAccessPermission
                    ) {
                        item(key = "anti_bypass_hint_banner") {
                            AntiBypassHintBanner(onSetupClick = onOpenRules)
                        }
                    }

                    item(key = "dial_section") {
                        DialSection(
                            timer = uiState.timer,
                            selectedDurationMinutes = uiState.preferences.customDurationMinutes,
                            nextWindowLabel = if (!isSystemOverlayWindow) uiState.nextWindowLabel else null,
                            showQuickDurations = !isLocked && !isSystemOverlayWindow,
                            isScreenInteractive = isScreenInteractive,
                            onSelectDurationMinutes = onSelectDurationMinutes,
                            onStartFocus = onStartFocus,
                        )
                    }

                    item(key = "allowed_apps_header") {
                        AllowedAppsHeader(
                            permittedCount = uiState.permittedAppRules.size + uiState.customAllowedApps.size,
                            isLocked = isLocked,
                        )
                    }

                    if (uiState.permittedAppRules.isEmpty() && uiState.customAllowedApps.isEmpty()) {
                        item(key = "allowed_apps_empty") {
                            EmptyAllowedAppsCard(
                                canManageRules = !isLocked && !isSystemOverlayWindow,
                                onOpenRules = onOpenApps,
                            )
                        }
                    } else {
                        items(
                            items = uiState.permittedAppRules,
                            key = { "builtin_${it.id}" },
                        ) { rule ->
                            AllowedAppRow(
                                rule = rule,
                                isLocked = isLocked,
                                isAudioPlaying = rule.iconKey == "audio" && uiState.activeAmbientTrack != AmbientTrack.NONE,
                                onClick = { handleOpenApp(rule) },
                            )
                        }
                        items(
                            items = uiState.customAllowedApps,
                            key = { "custom_${it.packageName}" },
                        ) { customApp ->
                            CustomOverlayAllowedAppRow(
                                app = customApp,
                                isBlockedConflict = customApp.packageName in blockedPackages,
                                isLocked = isLocked,
                                onClick = { handleOpenCustomApp(customApp) },
                            )
                        }
                    }
                }
            }
        }

        when (activeDialog) {
            is OverlayDialog.NotesDrawer -> {
                FocusNotesDialog(
                    initialNotes = uiState.preferences.focusNotesText,
                    onDismiss = { activeDialog = null },
                    onSave = { text ->
                        onSaveNotes(text)
                        activeDialog = null
                    },
                )
            }
            is OverlayDialog.AmbientAudioDrawer -> {
                AmbientAudioDialog(
                    activeTrack = uiState.activeAmbientTrack,
                    onSelectTrack = onSelectAmbientTrack,
                    onDismiss = { activeDialog = null },
                )
            }
            is OverlayDialog.AppFallback -> {
                val fallback = activeDialog as OverlayDialog.AppFallback
                AppLaunchFallbackDialog(
                    appName = fallback.appName,
                    detail = fallback.detail,
                    onDismiss = { activeDialog = null },
                )
            }
            null -> Unit
        }
    }
}

@Composable
private fun OverlayPermissionBanner(
    onGrantClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("overlay_permission_banner")
            .neuRaised(
                cornerRadius = 20.dp,
                backgroundColor = VesperPrimaryContainer,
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
                imageVector = Icons.Outlined.Layers,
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
                text = stringResource(R.string.overlay_permission_title),
                style = MaterialTheme.typography.labelMedium,
                color = VesperOnSurface,
            )
            Text(
                text = stringResource(R.string.overlay_permission_needed_desc),
                style = MaterialTheme.typography.labelSmall,
                color = VesperOnSurfaceVariant,
            )
        }

        Box(
            modifier = Modifier
                .testTag("grant_overlay_permission_button")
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
                    onClick = onGrantClick,
                )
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

@Composable
private fun AntiBypassHintBanner(
    onSetupClick: () -> Unit,
    title: String = stringResource(R.string.overlay_guard_hint_title),
    description: String = stringResource(R.string.overlay_guard_hint_desc),
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("anti_bypass_hint_banner")
            .neuRaised(
                cornerRadius = 20.dp,
                backgroundColor = VesperSurfaceContainer,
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
                imageVector = Icons.Outlined.Security,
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
        }

        Box(
            modifier = Modifier
                .testTag("setup_anti_bypass_button")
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
                    onClick = onSetupClick,
                )
                .padding(horizontal = 14.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.overlay_guard_hint_cta),
                style = MaterialTheme.typography.labelSmall,
                color = VesperOnPrimary,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DialSection(
    timer: ActiveTimerState,
    selectedDurationMinutes: Int,
    nextWindowLabel: String?,
    showQuickDurations: Boolean,
    isScreenInteractive: Boolean,
    onSelectDurationMinutes: (Int) -> Unit,
    onStartFocus: () -> Unit,
) {
    val quickDurations = remember { listOf(15, 25, 45, 60, 90) }
    val targetSweep = 360f * timer.progressFraction
    val animatedSweep = if (isScreenInteractive) {
        animateFloatAsState(
            targetValue = targetSweep,
            animationSpec = tween(durationMillis = 400, easing = FastOutSlowInEasing),
            label = "timer_arc_sweep",
        ).value
    } else {
        targetSweep
    }

    val statusText = when {
        timer.remainingSeconds == 0 -> stringResource(R.string.overlay_session_complete)
        !timer.isActive -> stringResource(R.string.overlay_ready_label)
        else -> timer.untilLabel
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = timer.sessionTitle,
                style = MaterialTheme.typography.headlineMedium,
                color = VesperOnSurface,
                textAlign = TextAlign.Center,
                modifier = Modifier.testTag("overlay_session_title"),
            )

            if (timer.isActive) {
                Row(
                    modifier = Modifier
                        .testTag("strict_lock_badge")
                        .neuPressed(
                            cornerRadius = 999.dp,
                            backgroundColor = VesperSurfaceContainerLow,
                        )
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Lock,
                        contentDescription = null,
                        tint = VesperPrimary,
                        modifier = Modifier.size(13.dp),
                    )
                    Text(
                        text = stringResource(R.string.overlay_lock_active_badge),
                        style = MaterialTheme.typography.labelSmall,
                        color = VesperPrimary,
                    )
                }
            } else if (!nextWindowLabel.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .testTag("next_window_pill")
                        .neuPressed(
                            cornerRadius = 999.dp,
                            backgroundColor = VesperSurfaceContainerLow,
                        )
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Schedule,
                        contentDescription = null,
                        tint = VesperPrimary,
                        modifier = Modifier.size(13.dp),
                    )
                    Text(
                        text = nextWindowLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = VesperOnSurfaceVariant,
                    )
                }
            }
        }

        // 224.dp circular neumorphic dial
        Box(
            modifier = Modifier
                .size(224.dp)
                .neuPressed(
                    backgroundColor = VesperSurfaceContainerLow,
                    isCircle = true,
                    strongRing = true,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val strokePx = 10.dp.toPx()
                val insetPx = 13.dp.toPx()
                val arcSize = Size(
                    width = size.width - insetPx * 2f,
                    height = size.height - insetPx * 2f,
                )
                val topLeft = Offset(insetPx, insetPx)

                drawArc(
                    color = VesperSurfaceDim,
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx),
                )

                if (animatedSweep > 0.5f) {
                    drawArc(
                        color = VesperPrimary,
                        startAngle = -90f,
                        sweepAngle = animatedSweep,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = strokePx, cap = StrokeCap.Round),
                    )
                }
            }

            // Inner Raised Dial Face (176.dp)
            Column(
                modifier = Modifier
                    .size(176.dp)
                    .neuRaised(
                        backgroundColor = VesperSurfaceContainer,
                        depth = NeuDepth.Raised,
                        isCircle = true,
                    ),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = timer.formattedTime,
                    style = MaterialTheme.typography.displayMedium,
                    color = VesperOnSurface,
                    modifier = Modifier.testTag("time_left_display"),
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.overlay_time_left),
                    style = MaterialTheme.typography.labelMedium,
                    color = VesperOnSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelSmall,
                    color = VesperPrimary,
                    modifier = Modifier.testTag("session_status_badge"),
                )
            }
        }

        // Quick duration chips when idle
        if (showQuickDurations) {
            val previewMinutes = ((timer.remainingSeconds + 59) / 60).coerceAtLeast(1)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                quickDurations.forEach { mins ->
                    val selected = previewMinutes == mins || selectedDurationMinutes == mins && previewMinutes == selectedDurationMinutes
                    Box(
                        modifier = Modifier
                            .testTag("focus_duration_chip_$mins")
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
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = ripple(color = VesperPrimary),
                                role = Role.Button,
                                onClick = { onSelectDurationMinutes(mins) },
                            )
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "${mins}m",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (selected) VesperPrimary else VesperOnSurfaceVariant,
                        )
                    }
                }
            }
        }

        // Tactile Session Controls Row
        if (!timer.isActive) {
            Row(
                modifier = Modifier
                    .testTag("start_focus_lock_button")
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
                        onClick = onStartFocus,
                    )
                    .padding(horizontal = 24.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Lock,
                    contentDescription = null,
                    tint = VesperOnPrimary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(R.string.overlay_start_focus),
                    style = MaterialTheme.typography.labelMedium,
                    color = VesperOnPrimary,
                )
            }
        }
    }
}

@Composable
private fun AllowedAppsHeader(
    permittedCount: Int,
    isLocked: Boolean,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.overlay_allowed_apps),
            style = MaterialTheme.typography.titleMedium,
            color = VesperOnSurface,
        )
        Text(
            text = stringResource(R.string.overlay_permitted_count, permittedCount),
            style = MaterialTheme.typography.labelSmall,
            color = if (isLocked) VesperPrimary else VesperOnSurfaceVariant,
            modifier = Modifier.testTag("permitted_count_label"),
        )
    }
}

@Composable
private fun AllowedAppsSection(
    permittedApps: List<AllowedAppRuleEntity>,
    customAllowedApps: List<CustomAllowedAppEntity>,
    blockedPackages: Set<String>,
    isLocked: Boolean,
    activeAmbientTrack: AmbientTrack,
    onOpenApp: (AllowedAppRuleEntity) -> Unit,
    onOpenCustomApp: (CustomAllowedAppEntity) -> Unit,
    onOpenRules: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AllowedAppsHeader(
            permittedCount = permittedApps.size + customAllowedApps.size,
            isLocked = isLocked,
        )
        if (permittedApps.isEmpty() && customAllowedApps.isEmpty()) {
            EmptyAllowedAppsCard(canManageRules = !isLocked, onOpenRules = onOpenRules)
        } else {
            permittedApps.forEach { rule ->
                AllowedAppRow(
                    rule = rule,
                    isLocked = isLocked,
                    isAudioPlaying = rule.iconKey == "audio" && activeAmbientTrack != AmbientTrack.NONE,
                    onClick = { onOpenApp(rule) },
                )
            }
            customAllowedApps.forEach { customApp ->
                CustomOverlayAllowedAppRow(
                    app = customApp,
                    isBlockedConflict = customApp.packageName in blockedPackages,
                    isLocked = isLocked,
                    onClick = { onOpenCustomApp(customApp) },
                )
            }
        }
    }
}

@Composable
private fun CustomOverlayAllowedAppRow(
    app: CustomAllowedAppEntity,
    isBlockedConflict: Boolean,
    isLocked: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(20.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("allowed_custom_app_row_${app.packageName}")
            .neuRaised(
                cornerRadius = 20.dp,
                backgroundColor = VesperSurfaceContainer,
                depth = NeuDepth.RaisedSmall,
            )
            .clip(shape)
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
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.weight(1f),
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
                    imageVector = if (isBlockedConflict) Icons.Outlined.WarningAmber else Icons.Filled.Apps,
                    contentDescription = app.appName,
                    tint = when {
                        isBlockedConflict -> VesperError
                        isLocked -> VesperPrimary
                        else -> VesperOnSurface
                    },
                    modifier = Modifier.size(20.dp),
                )
            }

            Column {
                Text(
                    text = app.appName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = VesperOnSurface,
                )
                Text(
                    text = stringResource(
                        if (isBlockedConflict) R.string.custom_allowlist_blocked_conflict_short
                        else R.string.custom_allowlist_custom_badge,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isBlockedConflict) VesperError else VesperOnSurfaceVariant,
                )
            }
        }

        Text(
            text = stringResource(
                if (isBlockedConflict) R.string.app_rules_mode_blocked
                else R.string.overlay_open_action,
            ),
            style = MaterialTheme.typography.labelSmall,
            color = if (isBlockedConflict) VesperError else VesperPrimary,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

@Composable
private fun AllowedAppRow(
    rule: AllowedAppRuleEntity,
    isLocked: Boolean,
    isAudioPlaying: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(20.dp)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("allowed_app_row_${rule.iconKey}")
            .neuRaised(
                cornerRadius = 20.dp,
                backgroundColor = VesperSurfaceContainer,
                depth = NeuDepth.RaisedSmall,
            )
            .clip(shape)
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
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.weight(1f),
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
                    tint = if (rule.isHighlighted || isAudioPlaying || isLocked) {
                        VesperPrimary
                    } else {
                        VesperOnSurface
                    },
                    modifier = Modifier.size(20.dp),
                )
            }

            Column {
                Text(
                    text = rule.appName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = VesperOnSurface,
                )
                Text(
                    text = if (isAudioPlaying) "Playing soundscape" else rule.permissionMode,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isAudioPlaying) VesperSuccess else VesperOnSurfaceVariant,
                )
            }
        }

        Text(
            text = stringResource(R.string.overlay_open_action),
            style = MaterialTheme.typography.labelSmall,
            color = VesperPrimary,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

@Composable
private fun EmptyAllowedAppsCard(
    canManageRules: Boolean,
    onOpenRules: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .neuRaised(
                cornerRadius = 20.dp,
                backgroundColor = VesperSurfaceContainer,
                depth = NeuDepth.RaisedSmall,
            )
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = Icons.Outlined.Tune,
            contentDescription = null,
            tint = VesperOnSurfaceVariant,
            modifier = Modifier.size(28.dp),
        )
        Text(
            text = stringResource(R.string.overlay_no_permitted_apps),
            style = MaterialTheme.typography.bodyMedium,
            color = VesperOnSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (canManageRules) {
            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .neuRaised(
                        cornerRadius = 999.dp,
                        backgroundColor = VesperPrimary,
                        depth = NeuDepth.RaisedSmall,
                    )
                    .clip(CircleShape)
                    .clickable(onClick = onOpenRules)
                    .padding(horizontal = 20.dp, vertical = 10.dp),
            ) {
                Text(
                    text = stringResource(R.string.overlay_open_rules),
                    style = MaterialTheme.typography.labelMedium,
                    color = VesperOnPrimary,
                )
            }
        }
    }
}

@Composable
private fun FocusNotesDialog(
    initialNotes: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var notes by remember(initialNotes) { mutableStateOf(initialNotes) }

    SafeBackHandler(enabled = true, onBack = onDismiss)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(VesperSurfaceContainerLowest.copy(alpha = 0.84f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            )
            .imePadding()
            .padding(16.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 480.dp)
                .neuRaised(
                    cornerRadius = 28.dp,
                    backgroundColor = VesperSurfaceContainer,
                    depth = NeuDepth.Raised,
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.notes_sheet_title),
                    style = MaterialTheme.typography.headlineMedium,
                    color = VesperOnSurface,
                )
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

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp)
                    .neuPressed(
                        cornerRadius = 16.dp,
                        backgroundColor = VesperSurfaceContainerLow,
                    )
                    .padding(16.dp),
            ) {
                if (notes.isEmpty()) {
                    Text(
                        text = stringResource(R.string.notes_sheet_placeholder),
                        style = MaterialTheme.typography.bodyMedium,
                        color = VesperOnSurfaceVariant,
                    )
                }
                BasicTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = VesperOnSurface),
                    cursorBrush = SolidColor(VesperPrimary),
                    modifier = Modifier.fillMaxSize(),
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .neuRaised(
                        cornerRadius = 999.dp,
                        backgroundColor = VesperPrimary,
                        depth = NeuDepth.RaisedSmall,
                    )
                    .clip(CircleShape)
                    .clickable { onSave(notes) }
                    .padding(vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.notes_sheet_save),
                    style = MaterialTheme.typography.labelMedium,
                    color = VesperOnPrimary,
                )
            }
        }
    }
}

@Composable
private fun AmbientAudioDialog(
    activeTrack: AmbientTrack,
    onSelectTrack: (AmbientTrack) -> Unit,
    onDismiss: () -> Unit,
) {
    val tracks = remember {
        listOf(
            AmbientTrack.NIGHT_RAIN to R.string.audio_track_rain,
            AmbientTrack.BROWN_NOISE to R.string.audio_track_brown_noise,
            AmbientTrack.VESPER_HUM to R.string.audio_track_vesper_hum,
        )
    }

    SafeBackHandler(enabled = true, onBack = onDismiss)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(VesperSurfaceContainerLowest.copy(alpha = 0.84f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            )
            .padding(16.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 480.dp)
                .neuRaised(
                    cornerRadius = 28.dp,
                    backgroundColor = VesperSurfaceContainer,
                    depth = NeuDepth.Raised,
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        text = stringResource(R.string.audio_sheet_title),
                        style = MaterialTheme.typography.headlineMedium,
                        color = VesperOnSurface,
                    )
                    Text(
                        text = stringResource(R.string.audio_sheet_subtitle),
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

            tracks.forEach { (track, titleRes) ->
                val isPlaying = activeTrack == track
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (isPlaying) {
                                Modifier.neuPressed(
                                    cornerRadius = 16.dp,
                                    backgroundColor = VesperSurfaceContainerLow,
                                )
                            } else {
                                Modifier.neuRaised(
                                    cornerRadius = 16.dp,
                                    backgroundColor = VesperSurfaceContainerHigh,
                                    depth = NeuDepth.RaisedSmall,
                                )
                            }
                        )
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { onSelectTrack(track) }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.MusicNote,
                            contentDescription = null,
                            tint = if (isPlaying) VesperPrimary else VesperOnSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = stringResource(titleRes),
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (isPlaying) VesperPrimary else VesperOnSurface,
                        )
                    }
                    Icon(
                        imageVector = if (isPlaying) Icons.Outlined.Stop else Icons.Filled.PlayArrow,
                        contentDescription = null,
                        tint = if (isPlaying) VesperPrimary else VesperOnSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun AppLaunchFallbackDialog(
    appName: String,
    detail: String,
    onDismiss: () -> Unit,
) {
    SafeBackHandler(enabled = true, onBack = onDismiss)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(VesperSurfaceContainerLowest.copy(alpha = 0.84f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            )
            .padding(16.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 480.dp)
                .neuRaised(
                    cornerRadius = 28.dp,
                    backgroundColor = VesperSurfaceContainer,
                    depth = NeuDepth.Raised,
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = stringResource(R.string.app_launch_fallback_title),
                style = MaterialTheme.typography.headlineSmall,
                color = VesperOnSurface,
            )
            Text(
                text = stringResource(R.string.app_launch_fallback_body, appName, detail),
                style = MaterialTheme.typography.bodyMedium,
                color = VesperOnSurfaceVariant,
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .neuRaised(
                        cornerRadius = 999.dp,
                        backgroundColor = VesperPrimary,
                        depth = NeuDepth.RaisedSmall,
                    )
                    .clip(CircleShape)
                    .clickable(onClick = onDismiss)
                    .padding(vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.close_action),
                    style = MaterialTheme.typography.labelMedium,
                    color = VesperOnPrimary,
                )
            }
        }
    }
}

@Composable
private fun SafeBackHandler(
    enabled: Boolean,
    onBack: () -> Unit,
) {
    if (LocalOnBackPressedDispatcherOwner.current != null) {
        BackHandler(enabled = enabled, onBack = onBack)
    }
}

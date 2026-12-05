package com.example

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.service.AdminReceiver
import com.example.service.FocusSessionController
import com.example.ui.components.PrayerFocusCallbacks
import com.example.ui.components.VesperBottomDock
import com.example.ui.navigation.VesperNavRoutes
import com.example.ui.screens.AppRuleBlockedScreen
import com.example.ui.screens.AppRulesScreen
import com.example.ui.screens.AutoTimeRestrictedScreen
import com.example.ui.screens.FocusSessionOverlayScreen
import com.example.ui.screens.SchedulesAndTimersScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.state.VesperViewModel
import com.example.ui.theme.VesperFocusTheme
import com.example.ui.theme.VesperSurface

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(VesperSurface.toArgb()),
            navigationBarStyle = SystemBarStyle.dark(VesperSurface.toArgb()),
        )
        setContent {
            VesperFocusTheme {
                VesperFocusApp()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        FocusSessionController.syncEnforcementFromClock(applicationContext)
    }
}

@Composable
fun VesperFocusApp(
    viewModel: VesperViewModel = viewModel(),
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val navController = rememberNavController()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val installedLauncherApps by viewModel.installedLauncherApps.collectAsStateWithLifecycle()
    val usedTodayMillisByPackage by viewModel.usedTodayMillisByPackage.collectAsStateWithLifecycle()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route ?: VesperNavRoutes.ROUTE_FOCUS

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = {},
    )

    val coarseLocationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { granted ->
            if (granted) {
                viewModel.detectPrayerLocationFromGps()
            } else {
                viewModel.onLocationPermissionDenied()
            }
        },
    )

    val requestCoarseLocationForPrayers: () -> Unit = {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            viewModel.detectPrayerLocationFromGps()
        } else {
            coarseLocationPermissionLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
    }

    val ensureNotificationPermission: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    val openOverlayPermissionSettings: () -> Unit = {
        requestOverlayPermission(context)
    }

    val openAccessibilityGuardSettings: () -> Unit = {
        openAccessibilitySettings(context)
    }

    val openUsageAccessGuardSettings: () -> Unit = {
        openUsageAccessSettings(context)
    }

    val openAutoTimeDateSettings: () -> Unit = {
        openDateTimeSettings(context)
    }

    val deviceAdminLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
        onResult = { viewModel.refreshGuardPermissions() },
    )

    val requestEnableDeviceAdmin: () -> Unit = {
        runCatching {
            deviceAdminLauncher.launch(AdminReceiver.buildEnableAdminIntent(context))
        }
    }

    val openExactAlarmPermissionSettings: () -> Unit = {
        openExactAlarmSettings(context)
    }

    // Refresh overlay & anti-bypass guard permissions and restore full-screen lock whenever returning
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshGuardPermissions()
                FocusSessionController.exitAllowedAppPassThrough()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val isSessionLocked = uiState.timer.isActive
    val isAutoTimeRestricted = !uiState.hasAutoTimeEnabled && !isSessionLocked
    val activeBlockNotice = uiState.appBlockNotice

    if (isAutoTimeRestricted) {
        BackHandler(enabled = true) {}
        AutoTimeRestrictedScreen(
            onOpenDateTimeSettings = openAutoTimeDateSettings,
        )
        return
    }

    if (!isSessionLocked && activeBlockNotice != null) {
        BackHandler(enabled = true) { viewModel.clearAppBlockNotice() }
        AppRuleBlockedScreen(
            notice = activeBlockNotice,
            onReturnToVesper = viewModel::clearAppBlockNotice,
        )
        return
    }

    // When a focus timer or schedule activates, immediately force the Focus screen to the front
    LaunchedEffect(isSessionLocked) {
        if (isSessionLocked && currentRoute != VesperNavRoutes.ROUTE_FOCUS) {
            navController.navigate(VesperNavRoutes.ROUTE_FOCUS) {
                popUpTo(VesperNavRoutes.ROUTE_FOCUS) { inclusive = false }
                launchSingleTop = true
            }
        }
    }

    // Prevent leaving the app via Back while locked into a focus session
    BackHandler(enabled = isSessionLocked) {}

    val navigateToTab: (String) -> Unit = { route ->
        if (!isSessionLocked && currentRoute != route) {
            navController.navigate(route) {
                popUpTo(VesperNavRoutes.ROUTE_FOCUS) {
                    saveState = true
                }
                launchSingleTop = true
                restoreState = true
            }
        }
    }

    val prayerCallbacks = PrayerFocusCallbacks(
        onToggleEnabled = {
            ensureNotificationPermission()
            viewModel.togglePrayerFocusEnabled()
        },
        onRequestGpsLocation = requestCoarseLocationForPrayers,
        onSelectCity = viewModel::selectPrayerCity,
        onSelectMethod = viewModel::setPrayerCalcMethod,
        onSelectMadhab = viewModel::setPrayerAsrMadhab,
        onChangeOffset = viewModel::setPrayerOffsetMinutes,
        onChangeJumuahDuration = viewModel::setJumuahDurationMinutes,
        onTogglePrayer = viewModel::toggleIndividualPrayer,
        onChangePrayerDuration = viewModel::setIndividualPrayerDuration,
        onStartPrayerNow = { slot ->
            ensureNotificationPermission()
            viewModel.startPrayerNow(slot)
            navController.navigate(VesperNavRoutes.ROUTE_FOCUS) {
                popUpTo(VesperNavRoutes.ROUTE_FOCUS) { inclusive = false }
                launchSingleTop = true
            }
        },
        onClearLocationMessage = viewModel::clearPrayerLocationMessage,
    )

    val showBottomDock = !isSessionLocked

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .background(VesperSurface),
        containerColor = VesperSurface,
        contentWindowInsets = WindowInsets.statusBars,
        bottomBar = {
            if (showBottomDock) {
                Box(
                    modifier = Modifier.background(VesperSurface),
                    contentAlignment = Alignment.Center,
                ) {
                    VesperBottomDock(
                        currentRoute = currentRoute,
                        onNavigate = navigateToTab,
                    )
                }
            }
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = VesperNavRoutes.ROUTE_FOCUS,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            enterTransition = { fadeIn() },
            exitTransition = { fadeOut() },
        ) {
            composable(VesperNavRoutes.ROUTE_FOCUS) {
                FocusSessionOverlayScreen(
                    uiState = uiState,
                    onStartFocus = {
                        ensureNotificationPermission()
                        viewModel.startCurrentPreviewSession()
                    },
                    onSelectDurationMinutes = viewModel::setCustomDuration,
                    onSaveNotes = viewModel::saveFocusNotes,
                    onSelectAmbientTrack = viewModel::selectAmbientTrack,
                    onOpenRules = { navigateToTab(VesperNavRoutes.ROUTE_SETTINGS) },
                    onOpenApps = { navigateToTab(VesperNavRoutes.ROUTE_APPS) },
                    onRequestOverlayPermission = openOverlayPermissionSettings,
                    onRequestExactAlarmPermission = openExactAlarmPermissionSettings,
                    onRequestEnableDeviceAdmin = requestEnableDeviceAdmin,
                    onDismissTimeLockNotice = viewModel::clearTimeLockNotice,
                    onDismissAppBlockNotice = viewModel::clearAppBlockNotice,
                )
            }

            composable(VesperNavRoutes.ROUTE_PLAN) {
                SchedulesAndTimersScreen(
                    uiState = uiState,
                    onToggleSchedule = viewModel::toggleSchedule,
                    onSaveSchedule = viewModel::saveSchedule,
                    onDeleteSchedule = viewModel::deleteSchedule,
                    onStartSchedule = { schedule ->
                        ensureNotificationPermission()
                        viewModel.startScheduleNow(schedule)
                        navController.navigate(VesperNavRoutes.ROUTE_FOCUS) {
                            popUpTo(VesperNavRoutes.ROUTE_FOCUS) { inclusive = false }
                            launchSingleTop = true
                        }
                    },
                    onDismissTimeLockNotice = viewModel::clearTimeLockNotice,
                    onRequestExactAlarmPermission = openExactAlarmPermissionSettings,
                    onOpenSettings = { navigateToTab(VesperNavRoutes.ROUTE_SETTINGS) },
                    onRequestEnableDeviceAdmin = requestEnableDeviceAdmin,
                    prayerCallbacks = prayerCallbacks,
                )
            }

            composable(VesperNavRoutes.ROUTE_APPS) {
                AppRulesScreen(
                    uiState = uiState,
                    installedApps = installedLauncherApps,
                    usedTodayMillisByPackage = usedTodayMillisByPackage,
                    onRefreshInstalledApps = viewModel::refreshInstalledAppsAndUsage,
                    onToggleAppBlocking = viewModel::setAppBlockingEnabled,
                    onRequestRuleChange = viewModel::requestAppRuleChange,
                    onToggleBlockWebsite = viewModel::setAppRuleBlockWebsite,
                    onAddBlockedDomain = viewModel::addBlockedDomain,
                    onRemoveBlockedDomain = viewModel::removeBlockedDomain,
                    onToggleAppPermitted = viewModel::toggleAppPermitted,
                    onCycleAppMode = viewModel::cycleAppPermissionMode,
                    onAddCustomAllowedApp = viewModel::addCustomAllowedApp,
                    onAddCustomAllowedApps = viewModel::addCustomAllowedApps,
                    onRemoveCustomAllowedApp = viewModel::removeCustomAllowedApp,
                    onDismissTimeLockNotice = viewModel::clearTimeLockNotice,
                    onRequestExactAlarmPermission = openExactAlarmPermissionSettings,
                    onOpenSettings = { navigateToTab(VesperNavRoutes.ROUTE_SETTINGS) },
                    onRequestEnableDeviceAdmin = requestEnableDeviceAdmin,
                    onBack = null,
                )
            }

            composable(VesperNavRoutes.ROUTE_SETTINGS) {
                SettingsScreen(
                    uiState = uiState,
                    onToggleBlockNotifications = viewModel::setBlockNotifications,
                    onToggleDimLockScreen = viewModel::setDimLockScreen,
                    onToggleAutoStartSchedules = viewModel::setAutoStartSchedules,
                    onToggleBlockInstalledWebApps = viewModel::setBlockInstalledWebApps,
                    onRequestOverlayPermission = openOverlayPermissionSettings,
                    onRequestAccessibilityGuard = openAccessibilityGuardSettings,
                    onRequestUsageAccess = openUsageAccessGuardSettings,
                    onRequestAutoTimeSettings = openAutoTimeDateSettings,
                    onRequestExactAlarmPermission = openExactAlarmPermissionSettings,
                    onRequestEnableDeviceAdmin = requestEnableDeviceAdmin,
                    onRequestDisableDeviceAdmin = viewModel::requestDisableDeviceAdmin,
                    onAttemptDisableDeviceAdminWithPassword = viewModel::attemptDisableDeviceAdminWithPassword,
                    onClearAdminDisableFeedback = viewModel::clearAdminDisableFeedback,
                    onActivatePasswordTimeLock = viewModel::activatePasswordTimeLock,
                    onActivateNoEarlyUnlockTimeLock = viewModel::activateNoEarlyUnlockTimeLock,
                    onExtendTimeLock = viewModel::extendTimeLock,
                    onAttemptEarlyUnlock = viewModel::attemptTimeLockEarlyUnlock,
                    onDismissTimeLockNotice = viewModel::clearTimeLockNotice,
                    onDismissUninstallProtectionNotice = viewModel::clearUninstallProtectionNotice,
                    onClearTimeLockUnlockFeedback = viewModel::clearTimeLockUnlockFeedback,
                    prayerCallbacks = prayerCallbacks,
                )
            }
        }
    }
}

private fun requestOverlayPermission(context: Context) {
    val intent = Intent(
        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
        Uri.parse("package:${context.packageName}"),
    ).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
}

private fun openAccessibilitySettings(context: Context) {
    val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
}

private fun openUsageAccessSettings(context: Context) {
    val specificIntent = Intent(
        Settings.ACTION_USAGE_ACCESS_SETTINGS,
        Uri.parse("package:${context.packageName}"),
    ).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    val launchedSpecific = runCatching {
        context.startActivity(specificIntent)
        true
    }.getOrDefault(false)
    if (!launchedSpecific) {
        val fallback = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(fallback) }
    }
}

private fun openDateTimeSettings(context: Context) {
    val intent = Intent(Settings.ACTION_DATE_SETTINGS).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
}

private fun openExactAlarmSettings(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val specificIntent = Intent(
            Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
            Uri.parse("package:${context.packageName}"),
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val launched = runCatching {
            context.startActivity(specificIntent)
            true
        }.getOrDefault(false)
        if (launched) return
    }
    val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
        data = Uri.parse("package:${context.packageName}")
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(fallback) }
}

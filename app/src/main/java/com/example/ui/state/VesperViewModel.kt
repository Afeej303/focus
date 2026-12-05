package com.example.ui.state

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.data.AllowedAppRuleEntity
import com.example.data.AppRule
import com.example.data.AppRuleMode
import com.example.data.BlockedDomainEntity
import com.example.data.CustomAllowedAppEntity
import com.example.data.FocusPreferences
import com.example.data.FocusPreferencesStore
import com.example.data.FocusRepository
import com.example.data.FocusScheduleEntity
import com.example.data.VesperFocusDatabase
import com.example.prayer.AdhanPrayerCalculator
import com.example.prayer.PrayerAsrMadhab
import com.example.prayer.PrayerCalcMethod
import com.example.prayer.PrayerCity
import com.example.prayer.PrayerName
import com.example.prayer.PrayerSettings
import com.example.prayer.PrayerTimeSlot
import com.example.service.AdminReceiver
import com.example.service.AppBlockNotice
import com.example.service.AppRulePolicyEngine
import com.example.service.BrowserDetectionStatus
import com.example.service.EarlyUnlockResult
import com.example.service.FocusGuardAccessibilityService
import com.example.service.FocusGuardEvaluator
import com.example.service.FocusScheduleScheduler
import com.example.service.FocusSessionController
import com.example.service.FocusWindowEngine
import com.example.service.InstalledLauncherApp
import com.example.service.InstalledLauncherAppsLoader
import com.example.service.PrayerConfigMutation
import com.example.service.RemoveAdminDecision
import com.example.service.TimeLockActivationResult
import com.example.service.TimeLockEngine
import com.example.service.TimeLockPrerequisiteFailure
import com.example.service.TimeLockState
import com.example.service.WebGuardEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class AmbientTrack(val id: String) {
    NONE("none"),
    NIGHT_RAIN("night_rain"),
    BROWN_NOISE("brown_noise"),
    VESPER_HUM("vesper_hum"),
}

data class ActiveTimerState(
    val sessionTitle: String = "Deep Work",
    val remainingSeconds: Int = 45 * 60,
    val maxSeconds: Int = 45 * 60,
    val isActive: Boolean = false,
    val untilLabel: String = "",
) {
    val formattedTime: String
        get() {
            val safe = remainingSeconds.coerceAtLeast(0)
            val hours = safe / 3600
            val mins = (safe % 3600) / 60
            val secs = safe % 60
            return if (hours > 0) {
                "%d:%02d:%02d".format(hours, mins, secs)
            } else {
                "%02d:%02d".format(mins, secs)
            }
        }

    val progressFraction: Float
        get() = if (maxSeconds <= 0) 0f else (remainingSeconds.toFloat() / maxSeconds.toFloat()).coerceIn(0f, 1f)
}

sealed class SetupPermissionPromptState {
    data object AllEnabled : SetupPermissionPromptState()

    data class MissingPermissions(
        val missingOverlay: Boolean,
        val missingAccessibility: Boolean,
        val missingUsageAccess: Boolean,
        val missingAutoTime: Boolean,
        val exactAlarmRecommended: Boolean = false,
    ) : SetupPermissionPromptState() {
        val missingCount: Int
            get() = listOf(
                missingOverlay,
                missingAccessibility,
                missingUsageAccess,
                missingAutoTime,
            ).count { it }
    }

    data class EnableUninstallProtection(
        val exactAlarmRecommended: Boolean = false,
    ) : SetupPermissionPromptState()

    data object RecommendedExactAlarm : SetupPermissionPromptState()
}

fun evaluateSetupPermissionPrompt(
    hasOverlayPermission: Boolean,
    hasAccessibilityGuard: Boolean,
    hasUsageAccessPermission: Boolean,
    hasExactAlarmPermission: Boolean,
    hasAutoTimeEnabled: Boolean,
    isDeviceAdminActive: Boolean,
): SetupPermissionPromptState {
    val allCorePermissionsEnabled = hasOverlayPermission &&
        hasAccessibilityGuard &&
        hasUsageAccessPermission &&
        hasAutoTimeEnabled
    val exactAlarmRecommended = !hasExactAlarmPermission
    return when {
        !allCorePermissionsEnabled -> SetupPermissionPromptState.MissingPermissions(
            missingOverlay = !hasOverlayPermission,
            missingAccessibility = !hasAccessibilityGuard,
            missingUsageAccess = !hasUsageAccessPermission,
            missingAutoTime = !hasAutoTimeEnabled,
            exactAlarmRecommended = exactAlarmRecommended,
        )
        !isDeviceAdminActive -> SetupPermissionPromptState.EnableUninstallProtection(
            exactAlarmRecommended = exactAlarmRecommended,
        )
        exactAlarmRecommended -> SetupPermissionPromptState.RecommendedExactAlarm
        else -> SetupPermissionPromptState.AllEnabled
    }
}

data class VesperUiState(
    val schedules: List<FocusScheduleEntity> = emptyList(),
    val allAppRules: List<AllowedAppRuleEntity> = emptyList(),
    val permittedAppRules: List<AllowedAppRuleEntity> = emptyList(),
    val customAllowedApps: List<CustomAllowedAppEntity> = emptyList(),
    val packageRules: List<AppRule> = emptyList(),
    val blockedDomains: List<BlockedDomainEntity> = emptyList(),
    val appBlockNotice: AppBlockNotice? = null,
    val preferences: FocusPreferences = FocusPreferences(),
    val timeLockState: TimeLockState = TimeLockState(),
    val timeLockNotice: String? = null,
    val uninstallProtectionNotice: String? = null,
    val timeLockUnlockFeedback: String? = null,
    val adminDisableFeedback: String? = null,
    val effectiveNowMillis: Long = System.currentTimeMillis(),
    val prayerSettings: PrayerSettings = PrayerSettings(),
    val prayerSlots: List<PrayerTimeSlot> = emptyList(),
    val prayerLocationMessage: String? = null,
    val nextWindowLabel: String? = null,
    val timer: ActiveTimerState = ActiveTimerState(),
    val activeAmbientTrack: AmbientTrack = AmbientTrack.NONE,
    val hasOverlayPermission: Boolean = false,
    val hasAccessibilityGuard: Boolean = false,
    val isAccessibilityServiceRunning: Boolean = false,
    val hasWebGuardEnabled: Boolean = false,
    val isWebGuardRunning: Boolean = false,
    val installedBrowsers: List<Pair<String, String>> = emptyList(),
    val browserDetectionStatus: Map<String, BrowserDetectionStatus> = emptyMap(),
    val hasUsageAccessPermission: Boolean = false,
    val hasAutoTimeEnabled: Boolean = true,
    val hasExactAlarmPermission: Boolean = true,
    val isDeviceAdminActive: Boolean = false,
    val isLoaded: Boolean = false,
) {
    val isGuardArmed: Boolean
        get() = FocusGuardEvaluator.isGuardArmed(
            accessibilityEnabled = hasAccessibilityGuard,
            usageAccessGranted = hasUsageAccessPermission,
            autoTimeEnabled = hasAutoTimeEnabled,
        )

    val isTimeLockActive: Boolean
        get() = TimeLockEngine.isActive(timeLockState, effectiveNowMillis)

    val setupPermissionPrompt: SetupPermissionPromptState
        get() = evaluateSetupPermissionPrompt(
            hasOverlayPermission = hasOverlayPermission,
            hasAccessibilityGuard = hasAccessibilityGuard,
            hasUsageAccessPermission = hasUsageAccessPermission,
            hasExactAlarmPermission = hasExactAlarmPermission,
            hasAutoTimeEnabled = hasAutoTimeEnabled,
            isDeviceAdminActive = isDeviceAdminActive,
        )
}

class VesperViewModel(
    application: Application,
) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val database = VesperFocusDatabase.getInstance(appContext)
    private val prefsStore = FocusPreferencesStore(appContext)
    private val repository = FocusRepository(database.focusDao(), prefsStore)

    private val _prayerLocationMessage = MutableStateFlow<String?>(null)
    private val _timeLockNotice = MutableStateFlow<String?>(null)
    private val _uninstallProtectionNotice = MutableStateFlow<String?>(null)
    private val _timeLockUnlockFeedback = MutableStateFlow<String?>(null)
    private val _adminDisableFeedback = MutableStateFlow<String?>(null)
    private val _installedLauncherApps = MutableStateFlow<List<InstalledLauncherApp>>(emptyList())
    val installedLauncherApps: StateFlow<List<InstalledLauncherApp>> = _installedLauncherApps.asStateFlow()

    private val _usedTodayMillisByPackage = MutableStateFlow<Map<String, Long>>(emptyMap())
    val usedTodayMillisByPackage: StateFlow<Map<String, Long>> = _usedTodayMillisByPackage.asStateFlow()

    private val _effectiveNowMillis = MutableStateFlow(System.currentTimeMillis())
    val effectiveNowMillis: StateFlow<Long> = _effectiveNowMillis.asStateFlow()

    val uiState: StateFlow<VesperUiState> = combine(
        repository.schedules,
        repository.allAppRules,
        repository.permittedAppRules,
        repository.preferences,
        FocusSessionController.timerState,
    ) { schedules, allRules, permittedRules, prefs, timer ->
        VesperUiState(
            schedules = schedules,
            allAppRules = allRules,
            permittedAppRules = permittedRules,
            preferences = prefs,
            timer = timer,
            isLoaded = true,
        )
    }.combine(repository.customAllowedApps) { state, customApps ->
        state.copy(customAllowedApps = customApps)
    }.combine(repository.packageRules) { state, pkgRules ->
        state.copy(packageRules = pkgRules)
    }.combine(repository.blockedDomains) { state, domains ->
        state.copy(blockedDomains = domains)
    }.combine(repository.timeLockState) { state, timeLock ->
        state.copy(timeLockState = timeLock)
    }.combine(_timeLockNotice) { state, notice ->
        state.copy(timeLockNotice = notice)
    }.combine(_uninstallProtectionNotice) { state, notice ->
        state.copy(uninstallProtectionNotice = notice)
    }.combine(FocusSessionController.timeLockKickbackNotice) { state, kickbackNotice ->
        state.copy(timeLockNotice = state.timeLockNotice ?: kickbackNotice)
    }.combine(_timeLockUnlockFeedback) { state, feedback ->
        state.copy(timeLockUnlockFeedback = feedback)
    }.combine(_adminDisableFeedback) { state, feedback ->
        state.copy(adminDisableFeedback = feedback)
    }.combine(_effectiveNowMillis) { state, now ->
        state.copy(effectiveNowMillis = now)
    }.combine(FocusSessionController.appBlockNotice) { state, notice ->
        state.copy(appBlockNotice = notice)
    }.combine(FocusSessionController.ambientTrack) { state, track ->
        state.copy(activeAmbientTrack = track)
    }.combine(FocusSessionController.overlayPermissionGranted) { state, granted ->
        state.copy(hasOverlayPermission = granted)
    }.combine(FocusSessionController.accessibilityGuardEnabled) { state, enabled ->
        state.copy(hasAccessibilityGuard = enabled)
    }.combine(FocusSessionController.accessibilityServiceRunning) { state, running ->
        state.copy(isAccessibilityServiceRunning = running)
    }.combine(FocusSessionController.webGuardEnabled) { state, enabled ->
        state.copy(hasWebGuardEnabled = enabled)
    }.combine(FocusSessionController.webGuardRunning) { state, running ->
        state.copy(isWebGuardRunning = running)
    }.combine(FocusSessionController.installedBrowsers) { state, browsers ->
        state.copy(installedBrowsers = browsers)
    }.combine(FocusSessionController.browserDetectionStatus) { state, status ->
        state.copy(browserDetectionStatus = status)
    }.combine(FocusSessionController.usageAccessGranted) { state, granted ->
        state.copy(hasUsageAccessPermission = granted)
    }.combine(FocusSessionController.autoTimeEnabled) { state, autoTime ->
        state.copy(hasAutoTimeEnabled = autoTime)
    }.combine(FocusSessionController.exactAlarmPermissionGranted) { state, exactAlarm ->
        state.copy(hasExactAlarmPermission = exactAlarm)
    }.combine(FocusSessionController.deviceAdminActive) { state, adminActive ->
        state.copy(isDeviceAdminActive = adminActive)
    }.combine(repository.prayerSettings) { state, prayerSettings ->
        val pinnedTz = FocusWindowEngine.resolvePinnedTimeZone(
            state.preferences.pinnedTimeZoneId.ifBlank {
                FocusSessionController.getPinnedTimeZone(appContext).id
            }
        )
        val upcoming = FocusWindowEngine.computeNextUpcomingWindow(
            nowMillis = state.effectiveNowMillis,
            schedules = state.schedules,
            autoStartSchedules = state.preferences.autoStartSchedules,
            prayerSettings = prayerSettings,
            timeZone = pinnedTz,
        )
        val nextLabel = upcoming?.let { next ->
            val fmt = SimpleDateFormat("hh:mm a", Locale.US).apply {
                this.timeZone = pinnedTz
            }
            appContext.getString(
                R.string.focus_next_window_label,
                next.title,
                fmt.format(Date(next.startTimeMillis)),
            )
        }
        state.copy(
            prayerSettings = prayerSettings,
            prayerSlots = AdhanPrayerCalculator.computeTodaySlots(
                settings = prayerSettings,
                timeZone = pinnedTz,
            ),
            nextWindowLabel = nextLabel,
        )
    }.combine(_prayerLocationMessage) { state, locationMessage ->
        state.copy(prayerLocationMessage = locationMessage)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = VesperUiState(
            prayerSlots = AdhanPrayerCalculator.computeTodaySlots(
                settings = PrayerSettings(),
                timeZone = FocusSessionController.getPinnedTimeZone(appContext),
            ),
        ),
    )

    init {
        FocusSessionController.initialize(appContext)
    }

    private fun postTimeLockBlockedNotice(state: TimeLockState, effectiveNowMillis: Long) {
        val remaining = TimeLockEngine.formatDurationRemaining(
            TimeLockEngine.remainingLockMillis(state, effectiveNowMillis),
        )
        _timeLockNotice.value = appContext.getString(R.string.time_lock_loosening_blocked, remaining)
    }

    private suspend fun checkBlockedByTimeLock(isLoosening: Boolean): Boolean {
        if (!isLoosening) return false
        val effectiveNow = FocusSessionController.getEffectiveNowMillis(appContext)
        _effectiveNowMillis.value = effectiveNow
        val state = repository.timeLockState.first()
        if (TimeLockEngine.isChangeBlockedByTimeLock(state, isLoosening = true, effectiveNowMillis = effectiveNow)) {
            postTimeLockBlockedNotice(state, effectiveNow)
            return true
        }
        return false
    }

    fun clearTimeLockNotice() {
        _timeLockNotice.value = null
        FocusSessionController.clearTimeLockKickbackNotice()
    }

    fun clearUninstallProtectionNotice() {
        _uninstallProtectionNotice.value = null
    }

    fun clearTimeLockUnlockFeedback() {
        _timeLockUnlockFeedback.value = null
    }

    fun clearAdminDisableFeedback() {
        _adminDisableFeedback.value = null
    }

    private fun postTimeLockPrerequisiteNotice(failure: TimeLockPrerequisiteFailure) {
        val messageRes = when (failure) {
            TimeLockPrerequisiteFailure.BOTH_MISSING -> R.string.time_lock_prereq_both_missing
            TimeLockPrerequisiteFailure.AUTO_TIME_OFF -> R.string.time_lock_prereq_auto_time_off
            TimeLockPrerequisiteFailure.ACCESSIBILITY_NOT_RUNNING -> R.string.time_lock_prereq_accessibility_off
            TimeLockPrerequisiteFailure.WEB_GUARD_NOT_RUNNING -> R.string.time_lock_prereq_web_guard_off
        }
        _timeLockNotice.value = appContext.getString(messageRes)
    }

    fun activateNoEarlyUnlockTimeLock(
        durationDays: Int,
        settingsProtection: com.example.service.SettingsProtection = com.example.service.SettingsProtection.TARGETED,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val effectiveNow = FocusSessionController.getEffectiveNowMillis(appContext)
            _effectiveNowMillis.value = effectiveNow
            val current = repository.timeLockState.first()
            val autoTimeEnabled = FocusGuardEvaluator.isAutoTimeEnabled(appContext)
            val accessibilityRunning = FocusGuardAccessibilityService.isRunning
            val webGuardRunning = com.example.service.WebGuardService.isRunning
            when (
                val result = TimeLockEngine.evaluateNoEarlyUnlockActivation(
                    current = current,
                    durationDays = durationDays,
                    effectiveNowMillis = effectiveNow,
                    autoTimeEnabled = autoTimeEnabled,
                    accessibilityRunning = accessibilityRunning,
                    settingsProtection = settingsProtection,
                    webGuardRunning = webGuardRunning,
                )
            ) {
                is TimeLockActivationResult.AlreadyActive -> {
                    postTimeLockBlockedNotice(current, effectiveNow)
                }
                is TimeLockActivationResult.PrerequisitesNotMet -> {
                    FocusSessionController.refreshGuardPermissions(appContext)
                    postTimeLockPrerequisiteNotice(result.failure)
                }
                is TimeLockActivationResult.Activated -> {
                    FocusSessionController.updateTimeLockStateCache(appContext, result.state)
                    repository.saveTimeLockState(result.state)
                    _timeLockNotice.value = null
                    _timeLockUnlockFeedback.value = null
                }
            }
        }
    }

    fun activatePasswordTimeLock(
        durationDays: Int,
        password: String,
        settingsProtection: com.example.service.SettingsProtection = com.example.service.SettingsProtection.TARGETED,
    ) {
        viewModelScope.launch {
            val effectiveNow = withContext(Dispatchers.IO) {
                FocusSessionController.getEffectiveNowMillis(appContext)
            }
            _effectiveNowMillis.value = effectiveNow
            val current = withContext(Dispatchers.IO) { repository.timeLockState.first() }
            if (TimeLockEngine.isActive(current, effectiveNow)) {
                postTimeLockBlockedNotice(current, effectiveNow)
                return@launch
            }
            val autoTimeEnabled = withContext(Dispatchers.IO) {
                FocusGuardEvaluator.isAutoTimeEnabled(appContext)
            }
            val accessibilityRunning = FocusGuardAccessibilityService.isRunning
            val webGuardRunning = com.example.service.WebGuardService.isRunning
            val prereqFailure = TimeLockEngine.checkActivationPrerequisites(
                autoTimeEnabled = autoTimeEnabled,
                accessibilityRunning = accessibilityRunning,
                settingsProtection = settingsProtection,
                webGuardRunning = webGuardRunning,
            )
            if (prereqFailure != null) {
                withContext(Dispatchers.IO) {
                    FocusSessionController.refreshGuardPermissions(appContext)
                }
                postTimeLockPrerequisiteNotice(prereqFailure)
                return@launch
            }
            if (password.length < TimeLockEngine.MIN_PASSWORD_LENGTH) return@launch
            val result = withContext(Dispatchers.Default) {
                TimeLockEngine.evaluatePasswordActivation(
                    current = current,
                    durationDays = durationDays,
                    password = password,
                    effectiveNowMillis = effectiveNow,
                    autoTimeEnabled = autoTimeEnabled,
                    accessibilityRunning = accessibilityRunning,
                    settingsProtection = settingsProtection,
                    webGuardRunning = webGuardRunning,
                )
            }
            when (result) {
                is TimeLockActivationResult.AlreadyActive -> {
                    postTimeLockBlockedNotice(current, effectiveNow)
                }
                is TimeLockActivationResult.PrerequisitesNotMet -> {
                    postTimeLockPrerequisiteNotice(result.failure)
                }
                is TimeLockActivationResult.Activated -> {
                    withContext(Dispatchers.IO) {
                        FocusSessionController.updateTimeLockStateCache(appContext, result.state)
                        repository.saveTimeLockState(result.state)
                    }
                    _timeLockNotice.value = null
                    _timeLockUnlockFeedback.value = null
                }
            }
        }
    }

    fun extendTimeLock(additionalDays: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            val effectiveNow = FocusSessionController.getEffectiveNowMillis(appContext)
            _effectiveNowMillis.value = effectiveNow
            val current = repository.timeLockState.first()
            val extended = TimeLockEngine.extendLock(current, additionalDays, effectiveNow)
            FocusSessionController.updateTimeLockStateCache(appContext, extended)
            repository.saveTimeLockState(extended)
            _timeLockNotice.value = null
        }
    }

    fun attemptTimeLockEarlyUnlock(candidatePassword: String) {
        viewModelScope.launch {
            val effectiveNow = withContext(Dispatchers.IO) {
                FocusSessionController.getEffectiveNowMillis(appContext)
            }
            _effectiveNowMillis.value = effectiveNow
            val current = withContext(Dispatchers.IO) { repository.timeLockState.first() }
            val result = withContext(Dispatchers.Default) {
                TimeLockEngine.attemptEarlyUnlock(
                    state = current,
                    candidatePassword = candidatePassword,
                    effectiveNowMillis = effectiveNow,
                )
            }
            when (result) {
                is EarlyUnlockResult.Unlocked -> {
                    withContext(Dispatchers.IO) {
                        FocusSessionController.updateTimeLockStateCache(appContext, result.clearedState)
                        repository.saveTimeLockState(result.clearedState)
                    }
                    _timeLockUnlockFeedback.value = null
                    _timeLockNotice.value = null
                    FocusSessionController.clearTimeLockKickbackNotice()
                }
                EarlyUnlockResult.NotAllowed -> {
                    _timeLockUnlockFeedback.value = appContext.getString(R.string.time_lock_no_early_unlock_error)
                }
                is EarlyUnlockResult.LockedOut -> {
                    val wait = TimeLockEngine.formatDurationRemaining(result.remainingLockoutMillis)
                    _timeLockUnlockFeedback.value = appContext.getString(R.string.time_lock_locked_out_error, wait)
                }
                is EarlyUnlockResult.WrongPassword -> {
                    withContext(Dispatchers.IO) {
                        FocusSessionController.updateTimeLockStateCache(appContext, result.updatedState)
                        repository.saveTimeLockState(result.updatedState)
                    }
                    _timeLockUnlockFeedback.value = if (result.lockoutTriggeredMillis > 0L) {
                        val wait = TimeLockEngine.formatDurationRemaining(result.lockoutTriggeredMillis)
                        appContext.getString(R.string.time_lock_lockout_triggered_error, wait)
                    } else {
                        appContext.getString(
                            R.string.time_lock_wrong_password_attempts_left,
                            result.attemptsRemainingBeforeLockout,
                        )
                    }
                }
            }
        }
    }

    fun requestDisableDeviceAdmin() {
        viewModelScope.launch(Dispatchers.IO) {
            val effectiveNow = FocusSessionController.getEffectiveNowMillis(appContext)
            _effectiveNowMillis.value = effectiveNow
            val current = repository.timeLockState.first()
            val decision = AdminReceiver.removeActiveAdminIfAllowed(
                timeLockState = current,
                effectiveNowMillis = effectiveNow,
                candidatePassword = null,
                performRemoveAdmin = { AdminReceiver.removeActiveAdmin(appContext) },
            )
            when (decision) {
                is RemoveAdminDecision.Allowed -> {
                    FocusSessionController.refreshDeviceAdminStatus(appContext)
                    _uninstallProtectionNotice.value = null
                    _adminDisableFeedback.value = null
                }
                is RemoveAdminDecision.RefusedLocked -> {
                    val remaining = TimeLockEngine.formatDurationRemaining(decision.remainingLockMillis)
                    _uninstallProtectionNotice.value = appContext.getString(
                        R.string.settings_uninstall_protection_locked_notice,
                        remaining,
                    )
                }
                is RemoveAdminDecision.LockedOut -> {
                    val wait = TimeLockEngine.formatDurationRemaining(decision.remainingLockoutMillis)
                    _uninstallProtectionNotice.value = appContext.getString(R.string.time_lock_locked_out_error, wait)
                }
                is RemoveAdminDecision.WrongPassword -> Unit
            }
        }
    }

    fun attemptDisableDeviceAdminWithPassword(candidatePassword: String) {
        viewModelScope.launch {
            val effectiveNow = withContext(Dispatchers.IO) {
                FocusSessionController.getEffectiveNowMillis(appContext)
            }
            _effectiveNowMillis.value = effectiveNow
            val current = withContext(Dispatchers.IO) { repository.timeLockState.first() }
            val decision = withContext(Dispatchers.Default) {
                AdminReceiver.removeActiveAdminIfAllowed(
                    timeLockState = current,
                    effectiveNowMillis = effectiveNow,
                    candidatePassword = candidatePassword,
                    performRemoveAdmin = { AdminReceiver.removeActiveAdmin(appContext) },
                )
            }
            when (decision) {
                is RemoveAdminDecision.Allowed -> {
                    withContext(Dispatchers.IO) {
                        decision.updatedLockState?.let { updated ->
                            FocusSessionController.updateTimeLockStateCache(appContext, updated)
                            repository.saveTimeLockState(updated)
                        }
                        FocusSessionController.refreshDeviceAdminStatus(appContext)
                    }
                    _adminDisableFeedback.value = null
                    _uninstallProtectionNotice.value = null
                }
                is RemoveAdminDecision.RefusedLocked -> {
                    val remaining = TimeLockEngine.formatDurationRemaining(decision.remainingLockMillis)
                    _adminDisableFeedback.value = appContext.getString(
                        R.string.settings_uninstall_protection_locked_notice,
                        remaining,
                    )
                }
                is RemoveAdminDecision.LockedOut -> {
                    val wait = TimeLockEngine.formatDurationRemaining(decision.remainingLockoutMillis)
                    _adminDisableFeedback.value = appContext.getString(
                        R.string.time_lock_locked_out_error,
                        wait,
                    )
                }
                is RemoveAdminDecision.WrongPassword -> {
                    withContext(Dispatchers.IO) {
                        FocusSessionController.updateTimeLockStateCache(appContext, decision.updatedState)
                        repository.saveTimeLockState(decision.updatedState)
                    }
                    _adminDisableFeedback.value = if (decision.lockoutTriggeredMillis > 0L) {
                        val wait = TimeLockEngine.formatDurationRemaining(decision.lockoutTriggeredMillis)
                        appContext.getString(R.string.time_lock_lockout_triggered_error, wait)
                    } else {
                        appContext.getString(
                            R.string.time_lock_wrong_password_attempts_left,
                            decision.attemptsRemainingBeforeLockout,
                        )
                    }
                }
            }
        }
    }

    fun refreshOverlayPermission() {
        FocusSessionController.refreshOverlayPermission(appContext)
    }

    fun refreshGuardPermissions() {
        FocusSessionController.refreshGuardPermissions(appContext)
        viewModelScope.launch(Dispatchers.IO) {
            _effectiveNowMillis.value = FocusSessionController.getEffectiveNowMillis(appContext)
        }
    }

    fun refreshInstalledAppsAndUsage() {
        viewModelScope.launch(Dispatchers.IO) {
            val effectiveNow = FocusSessionController.getEffectiveNowMillis(appContext)
            _effectiveNowMillis.value = effectiveNow

            val apps = InstalledLauncherAppsLoader.loadInstalledLauncherApps(appContext)
            _installedLauncherApps.value = apps

            val dailyLimitPackages = repository.packageRules.first()
                .filter { it.mode == AppRuleMode.DAILY_LIMIT }
                .map { it.packageName }
                .toSet()
            if (dailyLimitPackages.isNotEmpty()) {
                val pinnedTz = FocusSessionController.getPinnedTimeZone(appContext)
                _usedTodayMillisByPackage.value = InstalledLauncherAppsLoader.computeUsedTodayMillisBatch(
                    context = appContext,
                    targetPackages = dailyLimitPackages,
                    effectiveNowMillis = effectiveNow,
                    nowWallMillis = System.currentTimeMillis(),
                    pinnedTimeZone = pinnedTz,
                )
            } else {
                _usedTodayMillisByPackage.value = emptyMap()
            }
        }
    }

    fun requestAppRuleChange(
        packageName: String,
        mode: AppRuleMode?,
        limitMinutes: Int?,
        blockWebsite: Boolean = true,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val existing = repository.getPackageRule(packageName)
            val proposed = AppRulePolicyEngine.normalizeRule(
                packageName = packageName,
                mode = mode,
                limitMinutes = limitMinutes,
                blockWebsite = blockWebsite,
            )
            val isLoosening = AppRulePolicyEngine.isLooseningChange(existing, proposed)
            if (checkBlockedByTimeLock(isLoosening)) return@launch

            val effectiveNow = FocusSessionController.getEffectiveNowMillis(appContext)
            _effectiveNowMillis.value = effectiveNow
            repository.applyAppRuleChange(
                packageName = packageName,
                proposedMode = mode,
                proposedLimitMinutes = limitMinutes,
                blockWebsite = blockWebsite,
            )

            val dailyLimitPackages = repository.packageRules.first()
                .filter { it.mode == AppRuleMode.DAILY_LIMIT }
                .map { it.packageName }
                .toSet()
            if (dailyLimitPackages.isNotEmpty()) {
                val pinnedTz = FocusSessionController.getPinnedTimeZone(appContext)
                _usedTodayMillisByPackage.value = InstalledLauncherAppsLoader.computeUsedTodayMillisBatch(
                    context = appContext,
                    targetPackages = dailyLimitPackages,
                    effectiveNowMillis = effectiveNow,
                    nowWallMillis = System.currentTimeMillis(),
                    pinnedTimeZone = pinnedTz,
                )
            } else {
                _usedTodayMillisByPackage.value = emptyMap()
            }
        }
    }

    fun setAppRuleBlockWebsite(packageName: String, blockWebsite: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            val existing = repository.getPackageRule(packageName) ?: return@launch
            val proposed = existing.copy(blockWebsite = blockWebsite)
            val isLoosening = AppRulePolicyEngine.isLooseningChange(existing, proposed)
            if (checkBlockedByTimeLock(isLoosening)) return@launch
            repository.applyAppRuleChange(
                packageName = existing.packageName,
                proposedMode = existing.mode,
                proposedLimitMinutes = existing.limitMinutes,
                blockWebsite = blockWebsite,
            )
        }
    }

    fun addBlockedDomain(rawDomain: String) {
        val normalized = WebGuardEngine.normalizeDomainInput(rawDomain) ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val isLoosening = AppRulePolicyEngine.isBlockedDomainAddLoosening()
            if (checkBlockedByTimeLock(isLoosening)) return@launch
            repository.addBlockedDomain(normalized)
        }
    }

    fun removeBlockedDomain(domain: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val isLoosening = AppRulePolicyEngine.isBlockedDomainRemoveLoosening()
            if (checkBlockedByTimeLock(isLoosening)) return@launch
            repository.removeBlockedDomain(domain)
        }
    }

    fun clearAppBlockNotice() {
        FocusSessionController.clearAppBlockNotice()
    }

    fun startCurrentPreviewSession() {
        FocusSessionController.startCurrentPreviewSession(appContext)
    }

    fun startCustomTimer(minutes: Int, title: String? = null) {
        FocusSessionController.startFocusSession(
            context = appContext,
            minutes = minutes,
            title = title,
        )
    }

    fun startScheduleNow(schedule: FocusScheduleEntity) {
        FocusSessionController.startFocusSession(
            context = appContext,
            minutes = schedule.durationMinutes,
            title = schedule.label,
        )
    }

    fun startPrayerNow(slot: PrayerTimeSlot) {
        FocusSessionController.startOrExtendPrayerSession(
            context = appContext,
            minutes = slot.durationMinutes,
            title = slot.sessionTitle,
        )
    }

    /** Kept unwired from the UI. */
    fun endFocusSession() {
        FocusSessionController.endFocusSession(appContext)
    }

    fun setCustomDuration(minutes: Int) {
        FocusSessionController.setPreviewDuration(appContext, minutes)
        viewModelScope.launch {
            repository.setCustomDuration(minutes)
        }
    }

    fun toggleSchedule(schedule: FocusScheduleEntity) {
        viewModelScope.launch {
            val isLoosening = schedule.isEnabled // disabling an enabled schedule
            if (checkBlockedByTimeLock(isLoosening)) return@launch
            val nextOneTimeStart = if (!schedule.isEnabled && schedule.isOneTime) {
                val effectiveNow = FocusSessionController.getEffectiveNowMillis(appContext)
                val pinnedTz = FocusSessionController.getPinnedTimeZone(appContext)
                FocusWindowEngine.computeNextOneTimeStartMillis(
                    hour24 = schedule.hour24,
                    minute = schedule.minute,
                    nowMillis = effectiveNow,
                    timeZone = pinnedTz,
                )
            } else {
                schedule.oneTimeStartMillis
            }
            repository.toggleSchedule(schedule, nextOneTimeStartMillis = nextOneTimeStart)
            syncScheduleAlarms()
        }
    }

    fun saveSchedule(
        id: Long = 0,
        label: String,
        hour24: Int,
        minute: Int,
        durationMinutes: Int,
        daysMask: String,
        isEnabled: Boolean = true,
    ) {
        viewModelScope.launch {
            val existing = if (id > 0L) {
                repository.schedules.first().firstOrNull { it.id == id }
            } else {
                null
            }
            if (existing != null) {
                val isLoosening = TimeLockEngine.isScheduleEditLoosening(
                    existing = existing,
                    nextHour24 = hour24,
                    nextMinute = minute,
                    nextDurationMinutes = durationMinutes,
                    nextDaysMask = daysMask,
                    nextIsEnabled = isEnabled,
                )
                if (checkBlockedByTimeLock(isLoosening)) return@launch
            }
            val cleanDaysMask = daysMask.trim()
            val oneTimeStartMillis = if (cleanDaysMask.isEmpty()) {
                val effectiveNow = FocusSessionController.getEffectiveNowMillis(appContext)
                val pinnedTz = FocusSessionController.getPinnedTimeZone(appContext)
                val existingEndMillis = if (existing != null && existing.oneTimeStartMillis > 0L) {
                    existing.oneTimeStartMillis +
                        durationMinutes.coerceIn(1, FocusWindowEngine.MAX_WINDOW_MINUTES) * 60_000L
                } else {
                    0L
                }
                if (existing != null &&
                    existing.isOneTime &&
                    existing.hour24 == hour24 &&
                    existing.minute == minute &&
                    existingEndMillis > effectiveNow
                ) {
                    existing.oneTimeStartMillis
                } else {
                    FocusWindowEngine.computeNextOneTimeStartMillis(
                        hour24 = hour24,
                        minute = minute,
                        nowMillis = effectiveNow,
                        timeZone = pinnedTz,
                    )
                }
            } else {
                0L
            }
            repository.saveSchedule(
                id = id,
                label = label,
                hour24 = hour24,
                minute = minute,
                durationMinutes = durationMinutes,
                daysMask = cleanDaysMask,
                isEnabled = isEnabled,
                oneTimeStartMillis = oneTimeStartMillis,
            )
            syncScheduleAlarms()
        }
    }

    fun deleteSchedule(id: Long) {
        viewModelScope.launch {
            val existing = repository.schedules.first().firstOrNull { it.id == id }
            val isLoosening = existing?.isEnabled == true
            if (checkBlockedByTimeLock(isLoosening)) return@launch
            FocusScheduleScheduler.cancelAlarm(appContext, id)
            repository.deleteSchedule(id)
            syncScheduleAlarms()
        }
    }

    fun togglePrayerFocusEnabled() {
        viewModelScope.launch {
            val current = repository.prayerSettings.first()
            if (checkBlockedByTimeLock(isLoosening = current.enabled)) return@launch
            repository.setPrayerFocusEnabled(!current.enabled)
            syncPrayerAlarms()
        }
    }

    fun selectPrayerCity(city: PrayerCity) {
        viewModelScope.launch {
            val isLoosening = TimeLockEngine.isPrayerConfigMutationLoosening(PrayerConfigMutation.SELECT_CITY)
            if (checkBlockedByTimeLock(isLoosening)) return@launch
            _prayerLocationMessage.value = null
            repository.setPrayerLocation(
                locationName = city.displayLabel,
                latitude = city.latitude,
                longitude = city.longitude,
                suggestedMethod = city.defaultMethod,
            )
            syncPrayerAlarms()
        }
    }

    fun detectPrayerLocationFromGps() {
        viewModelScope.launch {
            val isLoosening = TimeLockEngine.isPrayerConfigMutationLoosening(PrayerConfigMutation.DETECT_LOCATION_GPS)
            if (checkBlockedByTimeLock(isLoosening)) return@launch
            _prayerLocationMessage.value = null
            val detected = withContext(Dispatchers.IO) {
                AdhanPrayerCalculator.resolveCoarseLocation(appContext)
            }
            if (detected != null) {
                repository.setPrayerLocation(
                    locationName = detected.displayLabel,
                    latitude = detected.latitude,
                    longitude = detected.longitude,
                    suggestedMethod = detected.defaultMethod,
                )
                syncPrayerAlarms()
            } else {
                _prayerLocationMessage.value = appContext.getString(R.string.prayer_location_unavailable)
            }
        }
    }

    fun onLocationPermissionDenied() {
        _prayerLocationMessage.value = appContext.getString(R.string.prayer_location_denied)
    }

    fun clearPrayerLocationMessage() {
        _prayerLocationMessage.value = null
    }

    fun setPrayerCalcMethod(method: PrayerCalcMethod) {
        viewModelScope.launch {
            val isLoosening = TimeLockEngine.isPrayerConfigMutationLoosening(PrayerConfigMutation.SET_CALC_METHOD)
            if (checkBlockedByTimeLock(isLoosening)) return@launch
            repository.setPrayerCalcMethod(method)
            syncPrayerAlarms()
        }
    }

    fun setPrayerAsrMadhab(madhab: PrayerAsrMadhab) {
        viewModelScope.launch {
            val isLoosening = TimeLockEngine.isPrayerConfigMutationLoosening(PrayerConfigMutation.SET_ASR_MADHAB)
            if (checkBlockedByTimeLock(isLoosening)) return@launch
            repository.setPrayerAsrMadhab(madhab)
            syncPrayerAlarms()
        }
    }

    fun setPrayerOffsetMinutes(offsetMinutes: Int) {
        viewModelScope.launch {
            val isLoosening = TimeLockEngine.isPrayerConfigMutationLoosening(PrayerConfigMutation.SET_OFFSET_MINUTES)
            if (checkBlockedByTimeLock(isLoosening)) return@launch
            repository.setPrayerOffsetMinutes(offsetMinutes)
            syncPrayerAlarms()
        }
    }

    fun setJumuahDurationMinutes(minutes: Int) {
        viewModelScope.launch {
            val current = repository.prayerSettings.first()
            val isLoosening = current.enabled && minutes < current.jumuahDurationMinutes
            if (checkBlockedByTimeLock(isLoosening)) return@launch
            repository.setJumuahDurationMinutes(minutes)
            syncPrayerAlarms()
        }
    }

    fun toggleIndividualPrayer(prayer: PrayerName) {
        viewModelScope.launch {
            val current = repository.prayerSettings.first()
            val isLoosening = current.enabled && current.isPrayerEnabled(prayer)
            if (checkBlockedByTimeLock(isLoosening)) return@launch
            repository.setIndividualPrayerEnabled(prayer, !current.isPrayerEnabled(prayer))
            syncPrayerAlarms()
        }
    }

    fun setIndividualPrayerDuration(prayer: PrayerName, minutes: Int) {
        viewModelScope.launch {
            val current = repository.prayerSettings.first()
            val isLoosening = current.enabled && current.isPrayerEnabled(prayer) &&
                minutes < current.durationFor(prayer, isFriday = false)
            if (checkBlockedByTimeLock(isLoosening)) return@launch
            repository.setIndividualPrayerDuration(prayer, minutes)
            syncPrayerAlarms()
        }
    }

    fun toggleAppPermitted(rule: AllowedAppRuleEntity) {
        viewModelScope.launch {
            // Enabling an app in focus allowlist widens access -> loosening
            val isLoosening = !rule.isPermitted
            if (checkBlockedByTimeLock(isLoosening)) return@launch
            repository.toggleAppPermitted(rule)
            FocusSessionController.refreshAllowedPackages(appContext)
        }
    }

    fun cycleAppPermissionMode(rule: AllowedAppRuleEntity) {
        viewModelScope.launch {
            val isLoosening = TimeLockEngine.isAppPermissionModeCycleLoosening(rule)
            if (checkBlockedByTimeLock(isLoosening)) return@launch
            repository.cycleAppPermissionMode(rule)
            if (!rule.isPermitted) {
                FocusSessionController.refreshAllowedPackages(appContext)
            }
        }
    }

    fun addCustomAllowedApp(packageName: String, appName: String) {
        addCustomAllowedApps(listOf(packageName to appName))
    }

    fun addCustomAllowedApps(apps: List<Pair<String, String>>) {
        if (apps.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            // Adding custom apps to the focus allowlist widens access -> loosening
            if (checkBlockedByTimeLock(isLoosening = true)) return@launch
            val eligible = apps.filter { (pkg, _) ->
                pkg.isNotBlank() && !FocusGuardEvaluator.isSettingsOrRestrictedSystemPackage(pkg)
            }
            if (eligible.isEmpty()) return@launch
            val effectiveNow = FocusSessionController.getEffectiveNowMillis(appContext)
            _effectiveNowMillis.value = effectiveNow
            eligible.forEach { (packageName, appName) ->
                repository.addCustomAllowedApp(
                    packageName = packageName,
                    appName = appName,
                    addedAtMillis = effectiveNow,
                )
            }
            FocusSessionController.refreshAllowedPackages(appContext)
        }
    }

    fun removeCustomAllowedApp(packageName: String) {
        viewModelScope.launch(Dispatchers.IO) {
            // Removing an app from the focus allowlist narrows access -> tightening (always allowed)
            repository.removeCustomAllowedApp(packageName)
            FocusSessionController.refreshAllowedPackages(appContext)
        }
    }

    fun setBlockNotifications(enabled: Boolean) {
        viewModelScope.launch { repository.setBlockNotifications(enabled) }
    }

    fun setDimLockScreen(enabled: Boolean) {
        viewModelScope.launch { repository.setDimLockScreen(enabled) }
    }

    fun setAutoStartSchedules(enabled: Boolean) {
        viewModelScope.launch {
            if (checkBlockedByTimeLock(isLoosening = !enabled)) return@launch
            repository.setAutoStartSchedules(enabled)
        }
    }

    fun setAppBlockingEnabled(enabled: Boolean) {
        viewModelScope.launch {
            if (checkBlockedByTimeLock(isLoosening = !enabled)) return@launch
            FocusSessionController.setAppBlockingEnabledCache(appContext, enabled)
            repository.setAppBlockingEnabled(enabled)
        }
    }

    fun setBlockInstalledWebApps(enabled: Boolean) {
        viewModelScope.launch {
            val current = repository.preferences.first().blockInstalledWebApps
            val isLoosening = AppRulePolicyEngine.isBlockInstalledWebAppsChangeLoosening(
                currentlyEnabled = current,
                proposedEnabled = enabled,
            )
            if (checkBlockedByTimeLock(isLoosening)) return@launch
            FocusSessionController.setBlockInstalledWebAppsCache(appContext, enabled)
            repository.setBlockInstalledWebApps(enabled)
        }
    }

    fun saveFocusNotes(notes: String) {
        viewModelScope.launch { repository.saveFocusNotes(notes) }
    }

    fun selectAmbientTrack(track: AmbientTrack) {
        FocusSessionController.selectAmbientTrack(track)
    }

    private suspend fun syncScheduleAlarms() {
        val currentSchedules = repository.schedules.first()
        val pinnedTz = FocusSessionController.getPinnedTimeZone(appContext)
        FocusScheduleScheduler.syncAllSchedules(appContext, currentSchedules, pinnedTz)
        FocusSessionController.onBootOrAlarmEvent(appContext)
    }

    private suspend fun syncPrayerAlarms() {
        val currentPrayerSettings = repository.prayerSettings.first()
        val pinnedTz = FocusSessionController.getPinnedTimeZone(appContext)
        FocusScheduleScheduler.syncPrayerAlarms(appContext, currentPrayerSettings, pinnedTz)
        FocusSessionController.onBootOrAlarmEvent(appContext)
    }
}

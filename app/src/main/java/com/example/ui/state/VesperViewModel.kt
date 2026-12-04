package com.example.ui.state

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.data.AllowedAppRuleEntity
import com.example.data.AppRule
import com.example.data.AppRuleMode
import com.example.data.FocusPreferences
import com.example.data.FocusPreferencesStore
import com.example.data.FocusRepository
import com.example.data.FocusScheduleEntity
import com.example.data.PendingAppRuleChange
import com.example.data.VesperFocusDatabase
import com.example.prayer.AdhanPrayerCalculator
import com.example.prayer.PrayerAsrMadhab
import com.example.prayer.PrayerCalcMethod
import com.example.prayer.PrayerCity
import com.example.prayer.PrayerName
import com.example.prayer.PrayerSettings
import com.example.prayer.PrayerTimeSlot
import com.example.service.AppBlockNotice
import com.example.service.FocusGuardEvaluator
import com.example.service.FocusScheduleScheduler
import com.example.service.FocusSessionController
import com.example.service.FocusWindowEngine
import com.example.service.InstalledLauncherApp
import com.example.service.InstalledLauncherAppsLoader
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

enum class AmbientTrack(val id: String) {
    NONE("none"),
    NIGHT_RAIN("night_rain"),
    BROWN_NOISE("brown_noise"),
    VESPER_HUM("vesper_hum"),
}

data class ActiveTimerState(
    val sessionTitle: String = "Deep Work",
    val remainingSeconds: Int = 23 * 60 + 40,
    val maxSeconds: Int = 45 * 60,
    val isActive: Boolean = false,
    val untilLabel: String = "Until 09:00 AM",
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

data class VesperUiState(
    val schedules: List<FocusScheduleEntity> = emptyList(),
    val allAppRules: List<AllowedAppRuleEntity> = emptyList(),
    val permittedAppRules: List<AllowedAppRuleEntity> = emptyList(),
    val packageRules: List<AppRule> = emptyList(),
    val pendingAppRuleChanges: List<PendingAppRuleChange> = emptyList(),
    val appBlockNotice: AppBlockNotice? = null,
    val preferences: FocusPreferences = FocusPreferences(),
    val prayerSettings: PrayerSettings = PrayerSettings(),
    val prayerSlots: List<PrayerTimeSlot> = emptyList(),
    val prayerLocationMessage: String? = null,
    val timer: ActiveTimerState = ActiveTimerState(),
    val activeAmbientTrack: AmbientTrack = AmbientTrack.NONE,
    val hasOverlayPermission: Boolean = false,
    val hasAccessibilityGuard: Boolean = false,
    val hasUsageAccessPermission: Boolean = false,
    val hasAutoTimeEnabled: Boolean = true,
    val isLoaded: Boolean = false,
) {
    val isGuardArmed: Boolean
        get() = FocusGuardEvaluator.isGuardArmed(
            guardEnabled = preferences.antiBypassGuardEnabled,
            accessibilityEnabled = hasAccessibilityGuard,
            usageAccessGranted = hasUsageAccessPermission,
            autoTimeEnabled = hasAutoTimeEnabled,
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
    }.combine(repository.packageRules) { state, pkgRules ->
        state.copy(packageRules = pkgRules)
    }.combine(repository.pendingAppRuleChanges) { state, pending ->
        state.copy(pendingAppRuleChanges = pending)
    }.combine(FocusSessionController.appBlockNotice) { state, notice ->
        state.copy(appBlockNotice = notice)
    }.combine(FocusSessionController.ambientTrack) { state, track ->
        state.copy(activeAmbientTrack = track)
    }.combine(FocusSessionController.overlayPermissionGranted) { state, granted ->
        state.copy(hasOverlayPermission = granted)
    }.combine(FocusSessionController.accessibilityGuardEnabled) { state, enabled ->
        state.copy(hasAccessibilityGuard = enabled)
    }.combine(FocusSessionController.usageAccessGranted) { state, granted ->
        state.copy(hasUsageAccessPermission = granted)
    }.combine(FocusSessionController.autoTimeEnabled) { state, autoTime ->
        state.copy(hasAutoTimeEnabled = autoTime)
    }.combine(repository.prayerSettings) { state, prayerSettings ->
        val pinnedTz = FocusWindowEngine.resolvePinnedTimeZone(
            state.preferences.pinnedTimeZoneId.ifBlank {
                FocusSessionController.getPinnedTimeZone(appContext).id
            }
        )
        state.copy(
            prayerSettings = prayerSettings,
            prayerSlots = AdhanPrayerCalculator.computeTodaySlots(
                settings = prayerSettings,
                timeZone = pinnedTz,
            ),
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

    fun refreshOverlayPermission() {
        FocusSessionController.refreshOverlayPermission(appContext)
    }

    fun refreshGuardPermissions() {
        FocusSessionController.refreshGuardPermissions(appContext)
        viewModelScope.launch(Dispatchers.IO) {
            val effectiveNow = FocusSessionController.getEffectiveNowMillis(appContext)
            _effectiveNowMillis.value = effectiveNow
            repository.applyDuePendingAppRuleChanges(effectiveNow)
        }
    }

    fun refreshInstalledAppsAndUsage() {
        viewModelScope.launch(Dispatchers.IO) {
            val effectiveNow = FocusSessionController.getEffectiveNowMillis(appContext)
            _effectiveNowMillis.value = effectiveNow
            repository.applyDuePendingAppRuleChanges(effectiveNow)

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
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val effectiveNow = FocusSessionController.getEffectiveNowMillis(appContext)
            _effectiveNowMillis.value = effectiveNow
            repository.requestAppRuleChange(
                packageName = packageName,
                proposedMode = mode,
                proposedLimitMinutes = limitMinutes,
                effectiveNowMillis = effectiveNow,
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

    fun cancelPendingAppRuleChange(packageName: String) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.cancelPendingAppRuleChange(packageName)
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
        viewModelScope.launch {
            repository.setCustomDuration(minutes)
        }
    }

    fun toggleSchedule(schedule: FocusScheduleEntity) {
        viewModelScope.launch {
            repository.toggleSchedule(schedule)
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
            repository.saveSchedule(
                id = id,
                label = label,
                hour24 = hour24,
                minute = minute,
                durationMinutes = durationMinutes,
                daysMask = daysMask,
                isEnabled = isEnabled,
            )
            syncScheduleAlarms()
        }
    }

    fun deleteSchedule(id: Long) {
        viewModelScope.launch {
            FocusScheduleScheduler.cancelAlarm(appContext, id)
            repository.deleteSchedule(id)
            syncScheduleAlarms()
        }
    }

    fun togglePrayerFocusEnabled() {
        viewModelScope.launch {
            val current = repository.prayerSettings.first()
            repository.setPrayerFocusEnabled(!current.enabled)
            syncPrayerAlarms()
        }
    }

    fun selectPrayerCity(city: PrayerCity) {
        viewModelScope.launch {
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
            repository.setPrayerCalcMethod(method)
            syncPrayerAlarms()
        }
    }

    fun setPrayerAsrMadhab(madhab: PrayerAsrMadhab) {
        viewModelScope.launch {
            repository.setPrayerAsrMadhab(madhab)
            syncPrayerAlarms()
        }
    }

    fun setPrayerOffsetMinutes(offsetMinutes: Int) {
        viewModelScope.launch {
            repository.setPrayerOffsetMinutes(offsetMinutes)
            syncPrayerAlarms()
        }
    }

    fun setJumuahDurationMinutes(minutes: Int) {
        viewModelScope.launch {
            repository.setJumuahDurationMinutes(minutes)
            syncPrayerAlarms()
        }
    }

    fun toggleIndividualPrayer(prayer: PrayerName) {
        viewModelScope.launch {
            val current = repository.prayerSettings.first()
            repository.setIndividualPrayerEnabled(prayer, !current.isPrayerEnabled(prayer))
            syncPrayerAlarms()
        }
    }

    fun setIndividualPrayerDuration(prayer: PrayerName, minutes: Int) {
        viewModelScope.launch {
            repository.setIndividualPrayerDuration(prayer, minutes)
            syncPrayerAlarms()
        }
    }

    fun toggleAppPermitted(rule: AllowedAppRuleEntity) {
        viewModelScope.launch {
            repository.toggleAppPermitted(rule)
            FocusSessionController.refreshAllowedPackages(appContext)
        }
    }

    fun cycleAppPermissionMode(rule: AllowedAppRuleEntity) {
        viewModelScope.launch {
            repository.cycleAppPermissionMode(rule)
        }
    }

    fun setBlockNotifications(enabled: Boolean) {
        viewModelScope.launch { repository.setBlockNotifications(enabled) }
    }

    fun setDimLockScreen(enabled: Boolean) {
        viewModelScope.launch { repository.setDimLockScreen(enabled) }
    }

    fun setAutoStartSchedules(enabled: Boolean) {
        viewModelScope.launch { repository.setAutoStartSchedules(enabled) }
    }

    fun setAntiBypassGuardEnabled(enabled: Boolean) {
        FocusSessionController.setAntiBypassGuardCache(enabled)
        viewModelScope.launch { repository.setAntiBypassGuardEnabled(enabled) }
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
